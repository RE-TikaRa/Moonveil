# Moonveil

Moonveil 是面向 Android 12 及以上的 arm64 和 x86_64 设备的多核心代理客户端。配置编排使用统一的节点、出站、规则树和 DNS 模型，运行时可选 Mihomo、Xray 或 sing-box。应用支持本地代理和 Android VPN 两种模式。

## 使用

- **首页**提供配置选择、VPN 与本地代理模式、连接和断开。没有配置时可添加订阅或导入文件，运行中可查看连接、重载和导出 PAC。
- **节点**提供代理组选择、模式切换、搜索、延迟测试和排序。
- **配置**集中显示本地配置和订阅，可导入文件、管理订阅来源和应用分流。更多菜单提供新建编排配置与密钥管理，配置详情保留完整编辑、导出和历史。原生配置转为独立编排副本后，订阅更新仍保留在原文档中。
- **工具**提供连接统计、规则、资源、日志和诊断。
- **设置**中的复写设置支持按原生字段名搜索，例如 `nameserver-policy`。选择“不修改”沿用配置，清空列表会覆盖原值。Meta 特性设置提供进程识别、流量嗅探、Geo 数据库和 age 密钥管理。

Clash 配置和 VMess、Shadowsocks 节点订阅都选 **Mihomo**。节点列表支持明文和 Base64，每行一条链接。导入纯节点列表后，默认通过所选节点转发流量。Xray 和 sing-box 读取各自的原生 JSON 配置。

Mihomo 随包提供 GeoIP、GeoSite、ASN 和 BundleMRS。首次离线启动时，核心可读取本地数据库，并按 `path-in-bundle` 提取规则。配置关联的文件、绑定的资源和手动导入的数据库优先于内置数据。

订阅名称留空时使用来源域名。高级选项可设置更新周期和请求方式。添加两条以上的远程订阅后，可在「配置 → 订阅」中选择「全部更新」。某条更新失败时保留上次可用的配置，其他订阅继续更新。

首次启动 VPN 需由系统授权。本地代理模式使用配置中的监听端口。各核心能表达的节点、路由和控制能力见[映射表](docs/design/core-generators.md)。部分支持的功能需要确认语义差异，无法表达的设置会阻止生成。

配置原文、节点凭据和订阅链接可能出现在导出文件或备份中。age 保护单个配置的导入和导出。解密后的本地文档与备份 ZIP 按明文保存，身份文件由系统文件选择器读写。详见[隐私政策](PRIVACY.md)。

## 构建与验证

使用 Windows、PowerShell 7、Git、Go 1.27、JDK、Android SDK 37.2 与 NDK。构建脚本通过 `ANDROID_HOME` 或 `ANDROID_SDK_ROOT` 定位 Android 工具链，在 Windows x64 上交叉编译两种 Android 架构。Kotlin 与 Java 目标为 JVM 17。项目的依赖与工具版本见[版本目录](gradle/libs.versions.toml)和 [Gradle Wrapper](gradle/wrapper/gradle-wrapper.properties)。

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

核心版本、源码提交与 AAR 摘要见[版本文件](gradle/core-versions.properties)。Gradle 按 ABI 分别生成调试安装包。`app/build/outputs/apk/debug/` 下的 `app-arm64-v8a-debug.apk` 用于 arm64 设备，`app-x86_64-debug.apk` 用于 x86_64 设备和对应的 Android Studio 虚拟设备。设备测试和实际流量验证见[测试策略](docs/design/testing-strategy.md)。

## 项目文档

[产品目标](docs/GOALS.md) · [系统架构](docs/ARCHITECTURE.md) · [详细设计](docs/design/README.md) · [架构决策](docs/decisions/README.md) · [界面规范](docs/UI_GUIDELINES.md)

项目使用 Serena 管理 Kotlin、YAML、JSON 和 Markdown 语言服务。项目记忆的引用可在根目录通过 `serena memories check` 检查。

## 许可与协议

[LICENSE](LICENSE) · [NOTICE](NOTICE) · [第三方组件](THIRD_PARTY_LICENSES.md) · [用户许可](EULA.md) · [服务条款](TERMS.md) · [免责声明](DISCLAIMER.md)
