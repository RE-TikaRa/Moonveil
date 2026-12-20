# Moonveil

Moonveil 是面向 Android 12+ 的原生 Mihomo 客户端，使用 Android `VpnService` 接入系统流量，并保留 Clash/Mihomo 原生配置格式。

## 工程基线

- Kotlin 2.5.0
- Android Gradle Plugin 9.5.3
- Gradle 9.9.4
- Compose Material 3 / Material 3 Expressive
- `minSdk 31`
- `targetSdk 37`
- 应用包名 `com.tikara.moonveil`

## 目录

```text
app/src/main/java/com/tikara/moonveil
├── core/clash       Mihomo 核心和控制器接口
├── core/model       运行状态与配置模型
├── core/vpn         Android VPN 服务边界
├── ui/theme         Compose 主题
└── MainActivity.kt  应用入口
```

配置文件、订阅、Provider、Override、Script、Geo 数据和运行状态分别由各自的数据层管理。Mihomo 核心通过 `core/clash` 接口接入，Android TUN 和前台服务通过 `core/vpn` 接入，界面不直接依赖核心实现。

界面严格遵照 Google Material 3 和 Material 3 Expressive，具体规则见 [docs/UI_GUIDELINES.md](docs/UI_GUIDELINES.md)。

完整产品目标见 [docs/GOALS.md](docs/GOALS.md)。配置页面已经接入 Profile 的本地持久化、URL/文件来源和删除操作。

Mihomo 核心构建和运行边界见 [docs/MIHOMO_CORE.md](docs/MIHOMO_CORE.md)。

许可和协议文件：

- [LICENSE](LICENSE)
- [EULA.md](EULA.md)
- [TERMS.md](TERMS.md)
- [PRIVACY.md](PRIVACY.md)
- [DISCLAIMER.md](DISCLAIMER.md)
- [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)
- [NOTICE](NOTICE)

## 构建

```powershell
.\gradlew.bat assembleDebug
```

Android SDK 需要包含 API 37 和对应的 Build Tools。构建使用 JDK 17。

## Serena

项目配置位于 `.serena/project.yml`，Kotlin、YAML、JSON 和 Markdown 文件均纳入 Serena 的语言服务范围。项目记忆位于 `.serena/memories`，可以在项目根目录运行以下命令检查引用。

```powershell
serena memories check
```
