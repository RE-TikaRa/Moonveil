# Moonveil 产品目标

Moonveil 是 Android 12+ 的原生 Mihomo 客户端，完整覆盖 Clash for Android 和 Clash Verge Rev 的可迁移能力，并保留 Clash/Mihomo 原生配置语义。

## 核心运行

- 内置并管理 Mihomo Android 核心
- 支持核心启动、停止、重启、重载、版本查询和运行日志
- 支持 TUN 模式和代理仅核心模式
- 通过 Android `VpnService` 管理 TUN、前台服务和 VPN 生命周期
- 支持应用包含、应用排除、局域网旁路、IPv4、IPv6 和 DNS 劫持
- 通过 Mihomo External Controller 访问配置、代理、规则、Provider、连接、日志、DNS 和流量
- 核心状态、VPN 状态和控制器状态使用统一状态模型

## 配置和订阅

- 保存本地配置、远程订阅、外部配置和临时配置
- 保留原始 YAML 文件
- 支持订阅名称、地址、User-Agent、更新时间和当前激活状态
- 支持手动更新、自动更新、通过当前代理更新和更新错误详情
- 支持 Proxy Provider、Rule Provider、Geo 数据和 Provider 文件管理
- 支持 Global Merge、Global Script、Profile Merge 和 Profile Script
- 运行配置按照固定顺序生成并经过 Mihomo 校验
- 支持配置文件编辑、导入、导出、复制、删除、排序和二维码分享
- 支持 Age 密钥和加密配置

## 代理、规则和 DNS

- 支持 Rule、Global、Direct 三种模式
- 支持 Select、URL-Test、Fallback、Load-Balance 和 Relay 代理组
- 支持节点搜索、筛选、排序、延迟测试和代理组切换
- 支持代理链、前置节点、后置节点和节点缺失提示
- 支持 Mihomo 规则类型、Rule Provider、规则前置和规则后置
- 支持从连接详情生成域名、IP、进程和路径规则
- 支持 Fake-IP、Redir-Host、Name Server、Fallback、Hosts、DoH、DoT、DoH3 和 DNS Policy
- 支持 Sniffer、GeoIP、GeoSite、ASN、MMDB 和 Meta 专属配置

## 连接、日志和诊断

- 展示活跃连接、来源应用、目标地址、代理链、命中规则和上下行流量
- 支持关闭单个连接和批量关闭连接
- 支持 Mihomo 日志、应用日志、历史日志、日志筛选、搜索、清理和导出
- 支持配置校验错误、核心启动错误、VPN 错误和网络错误的结构化展示
- 支持核心版本、运行时间、规则数量、内存、流量、IP、ASN 和网络接口信息
- 支持诊断信息导出

## 备份和系统集成

- 支持本地备份、WebDAV 备份、自动备份、历史记录、恢复、导入和导出
- 支持开机启动、自动重启、常驻通知、Quick Settings 和 App Shortcuts
- 支持 `clash://install-config`、`clashmeta://install-config` 和外部控制 Intent
- 支持 PAC 文件导出和代理仅核心模式
- 支持深色、浅色、系统主题、动态颜色、多语言和设置搜索

## UI 和质量

- 严格遵照 [docs/UI_GUIDELINES.md](UI_GUIDELINES.md)
- 使用 Material 3、Material 3 Expressive、Material 3 Adaptive 和 AndroidX 官方组件
- 使用单向数据流、ViewModel、Repository、DataStore、WorkManager 和可测试的核心接口
- 手机、平板和折叠屏使用官方自适应导航和布局
- 核心状态、配置状态、VPN 状态和页面状态可以恢复
- 配置处理、核心生命周期、Profile、Provider、VPN 和关键 UI 状态具备自动化测试
