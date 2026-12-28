# Mihomo Android 核心

Moonveil 使用 [MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo) 的正式发布标签。[核心版本文件](../gradle/core-versions.properties)记录标签、提交与 Go 桥使用的 age 版本。[Gradle](../app/build.gradle.kts) 通过[原生构建脚本](../scripts/build-core-binaries.ps1)调用 [Mihomo 构建脚本](../scripts/build-mihomo-bridge.ps1)。

## 构建与加载

| 文件 | 职责 |
| --- | --- |
| `libmihomo.so` | 带 `with_gvisor` 的 Android 可执行文件，负责 `-t` 原生配置校验 |
| `libmoonveil_core.so` | `with_gvisor,cmfa`、开启 CGO 的共享库，包含[核心桥](../native/bridge/bridge.go)与 [age 接口](../native/bridge/age.go) |
| `libmoonveil_jni.so` | NDK 编译的 [JNI 入口](../native/bridge/jni_bridge.c)，由 [NativeCore](../app/src/main/java/com/tikara/moonveil/core/clash/NativeCore.kt) 加载，[Age](../app/src/main/java/com/tikara/moonveil/core/config/Age.kt) 复用其专用线程 |

应用从 `app/native/arm64-v8a` 和 `app/native/x86_64` 分别打包上述文件。Gradle 配置要求安装时提取原生库，校验程序从 `applicationInfo.nativeLibraryDir` 执行。构建按目标 ABI 设置 Go 架构、Android NDK Clang 和 CGO。每个 ABI 使用独立的共享库与生成头文件目录。源码与发行说明需遵循[第三方组件许可](../THIRD_PARTY_LICENSES.md)。

Mihomo 与 libbox 的 Go 运行时都使用 Android 的 `TLS_SLOT_APP`。Mihomo 的 JNI 工作集中在独立线程。构建脚本通过 Go overlay 接入[设备时钟](../native/bridge/utils/clock.go)，连接开始时间和延迟记录随 Android 时区显示。

## 配置和数据

[配置流水线](design/config-pipeline.md)解析 Mihomo YAML、JSON 和节点链接列表，也可以从统一模型生成配置。两种路径都由 [prepareMihomo](../app/src/main/java/com/tikara/moonveil/core/generator/MihomoSettingsApplier.kt) 处理 Android 设置。它移除顶层 `tun`、`interface-name`、`routing-mark` 以及 `tun`、`redir`、`tproxy` 类型的具名监听器。生成文件采用 YAML 可读取的 JSON。

本地代理模式下，若没有具名监听器、有效的 HTTP、SOCKS 或混合端口，也没有针对这些端口的显式复写，应用会设置 `mixed-port: 7890`。监听范围取决于 `allow-lan` 与 `bind-address`。VPN 模式可独立于本地代理端口运行。

[离线数据清单](../gradle/geo.properties)固定上游提交与文件摘要。应用在校验和运行时按 `geodata-mode` 提供 `geoip.dat` 或 `geoip.metadb`，并提供 `geosite.dat` 和 `ASN.mmdb`。规则集声明 `path-in-bundle` 时才复制 `BundleMRS.7z`。文件优先级、缓存和导出范围见[资源管理](design/resource-management.md)。

## 启动、重载与停止

1. 独立程序使用 `-t -d <目录> -f <文件>` 校验配置。原生 HTTP 代理集和规则集先按原路径校验，再为运行配置绑定私有缓存。流水线原子发布会话目录。
2. 首次启动时，[核心桥](../native/bridge/bridge.go)在持久目录打开缓存。每次加载都切换工作目录与配置路径、清理 Geo 缓存，再执行 `config.Init` 和 `config.UnmarshalRawConfig`。订阅提供 age 身份文件时，核心桥在内存中为未指定 `age-secret-key` 的代理集填入身份，然后执行 `config.ParseRawConfig` 和 `hub.ApplyConfig`。
3. VPN 模式下，[服务](../app/src/main/java/com/tikara/moonveil/core/vpn/MoonveilVpnService.kt)创建系统接口。[运行时](../app/src/main/java/com/tikara/moonveil/core/engine/MihomoRuntime.kt)将描述符副本交给 TUN 监听器，并通过 [SocketProtector](../app/src/main/java/com/tikara/moonveil/core/engine/SocketProtector.kt) 保护出站套接字、查询 TCP 和 UDP 连接所属应用。启用系统代理时，Mihomo 另开动态回环 HTTP 端口。
4. 服务等待控制器响应，恢复仍可用的手动选择并订阅日志。运行时监听非 VPN 网络的 DNS 和设备时区变化。代理选择由 Moonveil 按配置保存。核心默认持久保存 Fake-IP 映射，可通过 `profile.store-fake-ip: false` 关闭。
5. 新旧会话都使用 Mihomo 且连接模式相同时，本地代理可复用运行时。VPN 还要求有效网络策略相同。重载会重新应用配置、恢复选择和订阅日志，保留原启动时间。其他切换重新建立运行时。激活失败时服务尝试恢复上一个会话。
6. 停止时断开日志流，移除网络和时区监听，关闭系统代理、TUN 和核心监听器。监听器释放描述符副本，服务关闭原描述符。独立的[日志录制](design/connections-and-diagnostics.md)可继续运行。

## 控制与测速

[MihomoControllerClient](../app/src/main/java/com/tikara/moonveil/core/clash/MihomoControllerClient.kt) 使用会话密钥访问 HTTP 控制器，禁止重定向。控制器默认绑定回环地址。显式复写可更改监听地址、认证和 CORS，也可增加独立的 TLS 端口。TLS 需要证书和私钥，端口须与 HTTP 不同。应用访问通配监听地址时使用对应的回环地址。

`cmfa` 嵌入模式限制了[配置写入接口](https://github.com/MetaCubeX/mihomo/blob/v1.19.36/hub/route/configs.go)。规则、全局和直连模式通过 JNI 调用 `tunnel.SetMode`。切换节点时，核心桥关闭代理链中包含该组的已有连接。规则命中次数来自[核心规则接口](https://github.com/MetaCubeX/mihomo/blob/v1.19.36/hub/route/rules.go)。

本组测速并发检查组内声明的代理集和同名兼容代理集，支持 `use`、`include-all`、`include-all-providers` 及组内节点。嵌套组测当前出口。结果按检测地址读取，状态码不符合预期时显示不可达。缺少合适的检测地址时按节点探测。全部测速递归展开成员、排除内置策略并去重。
