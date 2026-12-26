# Mihomo Android 核心

Moonveil 使用 [MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo) 的正式发布标签。[核心版本文件](../gradle/core-versions.properties)记录标签、提交与 Go 桥使用的 age 版本。[Gradle](../app/build.gradle.kts) 通过[原生构建脚本](../scripts/build-core-binaries.ps1)调用 [Mihomo 构建脚本](../scripts/build-mihomo-bridge.ps1)。

## 构建与加载

| 文件 | 职责 |
| --- | --- |
| `libmihomo.so` | 带 `with_gvisor` 的 Android 可执行文件，负责 `-t` 原生配置校验 |
| `libmoonveil_core.so` | `with_gvisor,cmfa`、开启 CGO 的共享库，包含[核心桥](../native/bridge/bridge.go)与 [age 接口](../native/bridge/age.go) |
| `libmoonveil_jni.so` | NDK 编译的 [JNI 入口](../native/bridge/jni_bridge.c)，由 [NativeCore](../app/src/main/java/com/tikara/moonveil/core/clash/NativeCore.kt) 和 [Age](../app/src/main/java/com/tikara/moonveil/core/config/Age.kt) 加载 |

应用从 `app/native/arm64-v8a` 和 `app/native/x86_64` 分别打包上述文件。Gradle 配置要求安装时提取原生库，校验程序从 `applicationInfo.nativeLibraryDir` 执行。构建按目标 ABI 设置 Go 架构、Android NDK Clang 和 CGO。每个 ABI 使用独立的共享库与生成头文件目录。源码与发行说明需遵循[第三方组件许可](../THIRD_PARTY_LICENSES.md)。

## 启动与停止

1. [配置流水线](design/config-pipeline.md)解析原生 YAML 或编译统一模型。生成文件使用 YAML 可读取的 JSON。运行配置使用本地控制器地址、会话密钥及当前目录的资源路径。应用移除核心自行建立 TUN 的配置。
2. 独立程序使用 `-t -d <目录> -f <文件>` 校验配置。通过后，流水线发布会话目录，服务创建 [MihomoRuntime](../app/src/main/java/com/tikara/moonveil/core/engine/MihomoRuntime.kt)。
3. JNI 启动入口设置工作目录和配置路径，再调用 `config.Init` 与 `hub.Parse`。本地代理模式只使用配置中的监听器。缺少本地入口时，原生配置默认建立回环混合端口 7890。
4. VPN 模式由 [MoonveilVpnService](../app/src/main/java/com/tikara/moonveil/core/vpn/MoonveilVpnService.kt) 建立接口。运行时将描述符副本交给 `sing_tun.New`，监听器关闭时释放副本。服务保留原描述符。地址、DNS、MTU 和应用策略见[网络边界](design/runtime-control.md)。
5. 服务等待控制器返回版本，恢复可用的代理选择并订阅日志。停止时断开日志流，关闭 TUN、本地入站、端口转发与 DNS 监听器，再关闭执行器和控制器。服务最后关闭系统描述符。

## 控制接口

[MihomoControllerClient](../app/src/main/java/com/tikara/moonveil/core/clash/MihomoControllerClient.kt) 访问回环 HTTP 控制器。使用会话密钥认证，禁止重定向。代理组、延迟、规则、连接、日志和 Provider 按各自接口读取。规则命中次数来自 [RuleExtra](https://github.com/MetaCubeX/mihomo/blob/v1.19.36/hub/route/rules.go)。

Android 的 `cmfa` 嵌入模式限制了 [配置写入接口](https://github.com/MetaCubeX/mihomo/blob/v1.19.36/hub/route/configs.go)。规则、全局和直连模式通过 JNI 调用 `tunnel.SetMode`。配置重载由服务重新生成并切换会话。桌面版控制器的 HTTP 测试无法覆盖 Android JNI 行为。
