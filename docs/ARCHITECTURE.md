# Moonveil 架构

## 运行边界

`MoonveilVpnService` 是 Android 网络入口，负责 VPN 生命周期、前台服务和 TUN 文件描述符。它不持有页面状态，也不负责配置编辑。

`MihomoCore` 描述核心的启动、停止、重载和版本能力。核心的具体 Android 原生绑定放在实现层，页面通过接口和控制器访问运行状态。

`MihomoController` 描述 External Controller 的运行时 API。代理组、规则、连接、日志、DNS、Provider 和流量数据都从这里进入应用状态。

`MihomoControllerClient` 通过本地 HTTP Controller 访问 Mihomo，统一处理 Bearer 密钥、超时、JSON 请求和 HTTP 错误。页面不创建 `HttpURLConnection`，也不拼接 Controller URL。

Mihomo 核心运行方式和当前 Android 接入边界见 [docs/MIHOMO_CORE.md](MIHOMO_CORE.md)。

## 配置处理

原始配置文件始终保留。运行配置由配置处理器按以下顺序生成：

```text
订阅原文
→ 应用设置回写
→ 全局 Merge
→ 全局 Script
→ 当前订阅 Merge
→ 当前订阅 Script
→ 应用设置最终回写
→ Mihomo 校验
```

配置编辑器只修改明确的字段或扩展文件，避免重新序列化时丢失原始文件中未识别的字段和注释。

## Android 入口

- TUN 模式使用 `VpnService`
- 代理仅核心模式只启动 Mihomo 本地监听
- 应用分流使用 `VpnService.Builder` 的应用包含与排除规则
- 常驻通知、Quick Settings 磁贴和 App Shortcuts 负责后台控制
- PAC 文件用于需要手动设置代理的场景

## 数据分层

- `core/model` 保存跨页面共享的数据模型
- `core/clash` 保存 Mihomo 核心和控制器抽象
- `core/profile` 保存 Profile 持久化、订阅元数据和页面状态
- `core/vpn` 保存 Android VPN 服务边界
- Profile 使用 Preferences DataStore 持久化，页面通过 ViewModel 读取 StateFlow
- 功能按领域放入独立 package，页面只依赖领域接口

界面实现遵循 [docs/UI_GUIDELINES.md](UI_GUIDELINES.md)，基础组件、图标、Token、自适应布局和动效均来自 Google Material 3、Material 3 Expressive 或 AndroidX 官方组件。
