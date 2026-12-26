# Moonveil 产品目标

Moonveil 面向 Android 12 及以上设备。应用参考 [Overcast](https://github.com/zetaloop/Overcast/tree/c904fdef9f560c8f34521f51b0cbfdf64d4f67fe) 的代理编排方式，用一份配置表达流量从何处进入、如何匹配规则、经过哪些节点以及如何解析域名。Mihomo、Xray 和 sing-box 分别负责执行各自支持的策略。

产品验收关注从导入、编辑、生成、校验到实际选路与状态回显的完整过程。功能范围与实现约束分别见[系统架构](ARCHITECTURE.md)、[详细设计](design/README.md)及[架构决策](decisions/README.md)。

## 配置与编排

- [配置模型](design/unified-config.md)用 UUID 关联用户、入站、节点、出站、规则、DNS 和外部资源。改名和排序保持引用关系。删除前展示受影响的对象。
- [代理编排](design/orchestration.md)以出站为统一目标。直连、拦截、DNS、代理、代理链和代理组有独立语义。多跳链明确入口、中间节点和出口顺序。代理组涵盖手动选择、延迟优选、顺序故障转移、负载均衡和串联。
- 入站管理覆盖 HTTP、SOCKS、混合端口及 Android TUN。共享账户可分配给不同监听器。系统应用允许列表、排除列表与核心内路由分别配置。
- 有序规则树支持嵌套与、或条件、父子作用域、同级排序和默认动作。条件包括域名、地址、端口、网络、协议、应用、进程路径、账户、入站、Geo 和规则集。新增规则可移至已有策略之前或之后，默认动作保持在末尾。
- DNS 编排涵盖上游、出站绑定、域名分流、Hosts、Fake-IP、Redir-Host 和备用解析服务器。UDP、TCP、DoT、DoH、DoH3 与 QUIC 以目标核心的传输能力为准。
- [核心生成器](design/core-generators.md)分别输出 Mihomo YAML 兼容配置、Xray JSON 和 sing-box JSON。扩展字段由所属核心声明。能力分为完整支持、部分支持和不支持。部分支持需明确展示差异并确认，不支持时说明核心、字段与原因并阻止生成。

## 来源与数据管理

- 在编排页创建、查看、导入、编辑、复制、排序、搜索、导出和删除文档。原生 YAML 或 JSON 可独立运行，转换后的编排副本拥有单独历史。草稿、校验用文件与临时导出目录不影响运行中的配置。
- [订阅](design/resource-management.md)保留名称、地址或系统文件引用、目标核心、请求标识、更新时间和来源历史。支持手动与周期更新，可经当前本地代理下载。失败时保留可用原文并显示原因。
- 支持订阅二维码、`clash://install-config` 和 `clashmeta://install-config`。外部链接先展示来源与核心，确认后再导入。单份文档和原文可用 age 加密。生成的原生配置包包含对应本地资源。
- 分别管理代理 Provider、规则 Provider、GeoIP、GeoSite、MMDB 和 ASN 文件。显示来源、格式、下载状态和历史，选择版本时保留引用。仅相关会话接收内容变更通知。
- [版本管理](design/data-migration.md)保留原文快照与不可变修订。历史恢复产生新版本。逐条迁移旧 Profile，按模式版本迁移配置。单份损坏的文档可独立恢复。
- [配置流水线](design/config-pipeline.md)按全局合并、全局脚本、配置合并、配置脚本的顺序处理输入。合并采用 JSON Merge Patch。[QuickJS](design/script-system.md) 限制时间、内存和输出，仅向脚本提供配置对象与受控上下文。

## 核心与 Android

- [核心会话](design/runtime-control.md)统一管理启动、停止、切换、重载、异常退出、版本查询和状态同步。支持本地代理、PAC 文件导出和 VPN。候选配置需通过核心原生校验，启动失败时尝试恢复前一会话。
- Android `VpnService` 管理授权、前台通知、应用选择、IPv4、IPv6、局域网旁路、DNS 拦截和描述符。支持开机恢复、系统重建服务、快捷设置磁贴、桌面快捷方式与需确认的外部控制请求。
- [Mihomo](MIHOMO_CORE.md) 使用 JNI 和本地控制器。[Xray](decisions/ADR-006-xray-grpc-controller.md) 使用进程与 gRPC，覆盖处理器列表、路由、统计、日志控制和 Observatory。[sing-box](decisions/ADR-005-sing-box-libbox-runtime.md) 使用 libbox 平台接口、命令服务和 Clash API。
- 代理界面按能力显示模式切换、节点搜索、筛选、排序、延迟和代理组选择。运行选择与配置绑定，重启时仅恢复仍存在的成员。

## 连接、诊断与恢复

- [连接与规则](design/connections-and-diagnostics.md)展示核心提供的来源、应用或进程、目标、IP、网络、代理链、命中策略和流量。支持关闭单个或全部连接，从详情生成域名、IP、应用或路径条件。Android 无法取得的进程信息留空。仅有汇总数据的核心展示统计。
- 日志支持级别筛选、搜索、清空和导出。诊断报告关联核心版本、配置修订、生成与迁移结果、资源状态、网络接口、运行错误和脱敏日志。连接地址及 ASN 仅取自可用元数据。
- [备份恢复](design/data-migration.md)覆盖本地手动与自动备份、导入导出、WebDAV 文件和目录历史、恢复目标及设置选择。恢复前校验清单、引用、内容和可用空间。数据提交与核心激活分别确认，并保留恢复前备份。

## 交互与验收

[界面](design/ui-information-architecture.md)按首页、配置、工具组织，遵循 [Material 3、Expressive 与 Adaptive 规范](UI_GUIDELINES.md)。手机、平板和折叠屏使用官方导航和列表详情布局。主题支持跟随系统、明暗模式和动态颜色。设置支持搜索，界面文案通过 Android 资源本地化。

[验收范围](design/implementation-order.md)与[测试策略](design/testing-strategy.md)覆盖模型、生成器、脚本、数据迁移、订阅、资源、备份、控制器、实际流量、系统 VPN、权限、进程重建和无障碍。设备、网络及远程服务依赖需记录实测环境与结果。
