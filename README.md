# Moonveil

Moonveil 是面向 Android 12 及以上的 arm64 和 x86_64 设备的多核心代理客户端。配置编排使用统一的节点、出站、规则树和 DNS 模型，运行时可选 Mihomo、Xray 或 sing-box。应用支持本地代理和 Android VPN 两种模式。

## 安装与连接

[Android APK 构建记录](https://github.com/RE-TikaRa/Moonveil/actions/workflows/android.yml)提供按架构拆分的调试包。多数 Android 手机使用 `app-arm64-v8a-debug.apk`，x86_64 模拟器使用 `app-x86_64-debug.apk`。覆盖安装要求签名一致。本机与 CI 的调试签名可能不同，迁移前可在「设置 → 备份与同步」导出备份。

1. 首次使用时，在首页添加订阅或导入本地文件。已有配置时，可从「配置 → 全部配置」继续导入。Clash 配置、VMess 和 Shadowsocks 节点列表选择 Mihomo。Xray 和 sing-box 使用各自的原生 JSON。
2. 选择连接方式并点「连接」。本地代理模式下，其他应用需要使用对应监听端口。VPN 模式由 Android 按应用分流和路由设置接管流量，首次连接需系统授权。
3. 连接后在「节点」选择代理组和出口，在「工具 → 连接」查看流量。切换 Mihomo 代理组成员时，经该组建立的连接会关闭，其他组的连接可保持。

## 日常使用

| 入口 | 操作 |
| --- | --- |
| 首页 | 选择配置、切换连接方式、重载、查看流量和导出 PAC |
| 节点 | 搜索、排序、选择显示列数、切换模式、测速和重试失败节点 |
| 配置 | 管理全部配置、订阅和应用分流。进入配置详情可编辑原文、管理关联文件和恢复历史版本 |
| 工具 | 查看连接、规则、Provider、日志和诊断。可在连接前开始录制日志，断开或重连后继续录制 |
| 设置 | 管理应用、网络、DNS、Mihomo 复写与 Meta 特性、控制器、全局变换及备份 |

### 订阅与文件

订阅可手动输入、扫码、从图片识别或由其他应用提供。二维码可选择带名称与核心的导入链接，或仅含原始地址。两种二维码都可能包含访问令牌。纯节点列表支持明文或 Base64，每行一条链接，导入后由手动选择组处理默认流量。

新建远程订阅时，名称留空使用域名，更新周期留空可采用服务端建议值，填 `0` 仅手动更新。更改来源、身份文件、User-Agent 或代理选项时，应用会重新读取并校验内容。失败时保留原配置，表单可继续修改。两条以上远程订阅可在「配置 → 订阅」中全部更新。

系统文件选择器可访问原文、关联文件和原文引用的已下载代理集与规则集。远程订阅原文只读。编辑下载的资源会保存独立快照，重载或重连后生效。带关联文件的配置无法转换成编排副本。各核心的编排能力和限制见[映射表](docs/design/core-generators.md)。

Mihomo 随包提供两种 GeoIP 数据库、GeoSite、ASN 和 BundleMRS。配置关联文件、绑定资源和手动导入的 Geo 数据优先于内置文件。规则集可通过 `path-in-bundle` 指定包内路径。首次离线使用仍需备好配置及其引用的其他远程资源。

### 网络与连接控制

- 「配置 → 应用分流」提供全部应用、允许列表和排除列表。VPN 运行中可点「重新连接并应用分流」。断开后，可在「设置 → 网络设置」启用 VPN 模式并选择 Mihomo 协议栈。
- 「设置 → DNS 设置」提供跨核心默认值，并显示当前 Mihomo 会话的 DNS 模式、上游和策略数。
- 「设置 → 复写设置 → DNS」集中管理 17 个 Mihomo 字段，可搜索 `nameserver-policy` 等原生字段名。选择「不修改」沿用原值，清空列表会覆盖原列表。选择「使用内置」会启用内置 Fake-IP 策略。「清空复写」会清除本页所有复写，包括 DNS 字段。跨核心设置仍保留。
- 「设置 → Meta 特性设置」提供进程识别、流量嗅探、Geo 文件和 age 密钥助手。
- 长按桌面图标可请求切换、连接或停止。支持的桌面还会显示节点、订阅和连接详情。外部控制默认需要确认，可为系统识别出的应用逐个授权，并在「设置 → 应用设置」撤销。自动化接口见[运行控制](docs/design/runtime-control.md)。
- 隐藏桌面图标后，可长按快捷设置中的 Moonveil 磁贴，或在支持的拨号器中输入 `*#*#66668345#*#*` 打开设置。

### 数据与诊断

单份配置可使用 age 加密导出。解密后的本地文档和备份 ZIP 按明文保存。每日自动备份可选，文件保存在本机。WebDAV 上传由用户发起。备份范围及恢复行为见[数据迁移](docs/design/data-migration.md)和[隐私政策](PRIVACY.md)。

若安装包缺少核心文件，或上次主进程崩溃、无响应，可先查看故障信息和最近日志，再进入运行诊断。日志及诊断文件仍可能包含域名、IP 和应用信息，分享前请检查内容。

## 构建与验证

[CI](.github/workflows/android.yml) 使用 Windows、PowerShell 7、Git、Go 1.27、JDK 21、Android SDK 37.2 与 NDK。构建脚本通过 `ANDROID_HOME` 或 `ANDROID_SDK_ROOT` 定位 Android 工具链，在 Windows x64 上交叉编译两种 Android 架构。Kotlin 与 Java 目标为 JVM 17。项目的依赖与工具版本见[版本目录](gradle/libs.versions.toml)和 [Gradle Wrapper](gradle/wrapper/gradle-wrapper.properties)。

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug assembleDebugAndroidTest lintDebug
```

[应用构建配置](app/build.gradle.kts)在 `preBuild` 中准备原生组件和[离线数据](gradle/geo.properties)。首次构建需要下载上游源码、Go 模块、libbox 和 MetaCubeX 数据文件。原生构建产物位于 `app/native/<ABI>`，libbox 位于 `app/libs`。软件包名为 `com.tikara.moonveil`。

| 组件 | Android 接入 |
| --- | --- |
| [Mihomo](docs/MIHOMO_CORE.md) | 独立校验程序、Go 共享库与 JNI |
| [Xray](docs/decisions/ADR-006-xray-grpc-controller.md) | Go overlay 构建的独立进程，使用本地套接字传递描述符和调用 gRPC |
| [sing-box](docs/decisions/ADR-005-sing-box-libbox-runtime.md) | 与源码版本一致且校验摘要的 libbox AAR |
| [QuickJS-NG](docs/design/script-system.md) | NDK 编译的受限配置转换环境 |

加入 `-PhostChecks` 可运行三种核心的 Windows 回环流量测试。上面的命令会构建设备测试包，设备测试需单独运行。CI 由工作流页面手动触发，构建成功后上传两个架构的主 APK。

核心版本、源码提交与 AAR 摘要见[版本文件](gradle/core-versions.properties)。调试包输出到 `app/build/outputs/apk/debug/`。设备测试和实际流量验证见[测试策略](docs/design/testing-strategy.md)。

## 项目文档

[产品目标](docs/GOALS.md) · [系统架构](docs/ARCHITECTURE.md) · [详细设计](docs/design/README.md) · [架构决策](docs/decisions/README.md) · [界面规范](docs/UI_GUIDELINES.md)

项目使用 Serena 管理 Kotlin、YAML、JSON 和 Markdown 语言服务。项目记忆的引用可在根目录通过 `serena memories check` 检查。

## 许可与协议

[LICENSE](LICENSE) · [NOTICE](NOTICE) · [第三方组件](THIRD_PARTY_LICENSES.md) · [用户许可](EULA.md) · [服务条款](TERMS.md) · [免责声明](DISCLAIMER.md)
