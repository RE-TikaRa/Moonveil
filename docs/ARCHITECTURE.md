# Moonveil 系统架构

Moonveil 在单一 Android 应用模块中划分配置编辑、目标编译和核心运行三个职责。配置以文档和修订号标识。一次运行只使用一个核心。用户正在编辑的版本、已保存版本和正在运行的版本可以不同。

## 组件关系

```mermaid
flowchart TB
    UI[Material 3 UI] --> Models[ViewModel]
    Models --> Library[ConfigRepository]
    Models --> Profiles[ProfileRepository]
    Models --> Resources[ResourceRepository]
    Models --> Backup[BackupRepository]
    Jobs[JobScheduler] --> Profiles
    Jobs --> Resources
    Jobs --> Backup
    Profiles --> Library
    Profiles --> Pipeline
    Library --> DB[(Room)]
    Resources --> DB
    Backup --> DB
    Backup --> Files[(原文和资源文件)]
    Library --> Files
    Resources --> Files
    Backup --> Prefs[(DataStore)]
    Picker[Android 文件选择器] --> Documents[ProfileDocumentsProvider]
    Documents --> Library
    Documents --> Profiles
    UI --> Recorder[LogRecordingService]
    Recorder --> Log[RuntimeLog]
    UI --> Service[MoonveilVpnService]
    Service --> Log
    Service --> Pipeline[ConfigGenerationPipeline]
    Pipeline --> Library
    Pipeline --> Resources
    Pipeline --> Prefs
    Pipeline --> Generators[三种生成器和原生校验]
    Generators --> Session[CoreSession]
    Session --> Runtime[CoreRuntimeFactory]
    Service --> Runtime
    Runtime --> Cores[Mihomo JNI / Xray 进程 / libbox]
    Cores --> Controller[Clash API / Xray gRPC]
    Controller --> Models
    Service --> Status[RuntimeMonitor]
    Status --> Models
```

[源代码目录](../app/src/main/java/com/tikara/moonveil)按职责组织。界面通过状态流订阅数据，操作经仓库、控制器或服务执行。应用与核心之间的原生调用集中在 [native](../native) 和运行时适配器中。

| 包 | 数据和接口 |
| --- | --- |
| `core/config` | `ConfigDocument`、编解码、迁移、原生导入、依赖校验、Room、配置仓库与系统文档接口 |
| `core/generator` | `CompiledGraph`、`GenerationContext`、目标能力与三个 `CoreConfigGenerator` 实现 |
| `core/pipeline` | 合并、QuickJS、资源解析、原生校验、发布及原生导出 |
| `core/profile`、`core/resource` | 来源、旧订阅迁移、下载、资源修订和后台调度 |
| `core/access`、`core/settings` | 应用分流、外部控制授权、网络、主题、复写和全局变换 |
| `core/vpn`、`core/engine` | 系统入口、TUN、核心创建与生命周期 |
| `core/clash`、`core/xray` | 控制器协议、运行页面状态和核心差异 |
| `core/model`、`core/runtime` | 共享数据类型、运行状态、流量采样、会话选择、更新事件和日志录制 |
| `core/backup`、`core/diagnostics` | 备份、恢复、WebDAV 与诊断导出 |
| `ui`、`MainActivity` | 自适应导航、配置编辑、权限请求、外部链接和文件选择 |

## 文档与编译

[统一配置图](design/unified-config.md)以 UUID 表达引用。节点保存协议与端点。代理出站引用节点，代理组和代理链引用其他出站。规则动作与 DNS 上游可引用出站。入站账户描述代理客户端的身份。Android 应用范围独立保存在 `PlatformNetworkPolicy`。

[编译器](design/orchestration.md)检查引用、循环和默认动作的位置。子规则在父条件内按顺序匹配，父动作处理其余流量。生成器按目标核心解析标签，展开代理链，并检查核心专属扩展。可保存尚未满足目标能力的文档。生成时，未确认的部分支持项和无法表示的字段都会阻止输出。

[配置流水线](design/config-pipeline.md)从 Room 读取当前文档，指定预期修订号时还会检查版本是否一致。原生文档解析快照，编排文档解码统一模型。两者都依次执行全局合并、全局脚本、配置合并、配置脚本，再应用 Android 设置。每个[脚本](design/script-system.md)使用独立的 QuickJS 上下文。

带关联文件的文档保留原生格式。原生转编排时，配置自身的合并和脚本先作用于原生对象，结果生成独立文档。原有脚本与快照保留在来源文档中。应用级变换在运行时读取，避免重复执行。从编排配置生成核心配置时，导出器会移除应用控制接口，配置包另含引用的本地资源。导出原文则保留主文件快照内容。

流水线将关联文件、绑定的 Geo 文件和 Mihomo 本地资源复制到工作目录。sing-box 的本地规则集引用稳定的私有文件。Mihomo 从应用资产中取用缺少的 Geo 文件和按需启用的 BundleMRS。原生 HTTP 代理集和规则集先按原路径校验，运行时再绑定配置专属缓存。

生成器在独立目录写入配置，流水线执行原生校验。同一文件系统内重命名目录后，服务得到包含路径、修订号、网络策略、资源引用和控制信息的 `CoreSession`。生成失败不影响运行中的核心。切换期间保留原会话文件，便于启动失败时重新打开。

## Android 运行与控制

[服务](design/runtime-control.md)串行处理启动、重载、停止、更新、恢复及异常事件。界面取得 VPN 授权后提交 `StartRequest`。服务再次检查授权，通过 `VpnService.Builder` 配置地址、路由、DNS 和应用范围。仅本地代理模式跳过系统接口创建。Android 12 使用互补路由，API 33 起可排除前缀。

| 核心 | 配置与生命周期 | 状态与操作 |
| --- | --- | --- |
| [Mihomo](MIHOMO_CORE.md) | 独立程序校验，JNI 启动，共享库持有 TUN 副本 | Clash API 读写代理和连接，JNI 切换模式 |
| [Xray](decisions/ADR-006-xray-grpc-controller.md) | 原生进程校验并启动，本地套接字传递文件描述符 | 私有套接字调用 gRPC，读取处理器、统计、路由和探测结果 |
| [sing-box](decisions/ADR-005-sing-box-libbox-runtime.md) | libbox 校验，命令服务启动，平台接口提供 TUN | Clash API 控制代理，命令客户端接收日志 |

Mihomo 在连接模式一致且 VPN 策略未变时可以复用运行时和接口，重新应用配置并恢复选择。切换核心、切换连接模式或更改 VPN 策略时，服务重新建立运行时。`RuntimeMonitor` 发布状态、会话、启动时间、流量样本及错误。控制器就绪后保存可恢复请求。切换失败可同时显示原会话与新错误。主动停止和 VPN 撤销清除自动恢复标志，手动重连保留上次请求。异常仅作用于发出事件的运行实例。

[外部控制](design/runtime-control.md)由主界面接收。应用用包名、UID 和签名证书确认调用方身份，授权记录单独保存在本机。未授权或无法识别的请求需用户确认。系统磁贴和运行通知通过应用内部服务控制连接。

[连接页](design/connections-and-diagnostics.md)只使用核心提供的观测值。新规则在保存前校验候选配置、来源会话和修订号。原生来源生成独立副本。服务仅在原会话仍有效时应用该更新。

## 持久化与一致性

Room 持有文档、不可变修订、快照描述、资源版本及恢复中的偏好记录。原文和资源位于私有文件目录，运行文件位于禁止备份的目录。Preferences DataStore 保存设置、应用选择、上次请求和代理组选择。旧版订阅按条迁移，保留原数据。详见[存储与迁移](design/data-migration.md)。

[订阅和资源](design/resource-management.md)通过持久化的 Android JobScheduler 任务更新。保存时比较版本。常规刷新只改变流量或到期信息时写入元数据并保留当前会话。用户更换来源或请求参数时，即便内容相同也会重新校验。更新事件携带来源标识，服务检查配置、资源依赖和预期版本。

[系统文档接口](../app/src/main/java/com/tikara/moonveil/core/config/ProfileDocumentsProvider.kt)按授权范围公开原文、关联文件和原文引用的可见缓存。外部编辑先写临时文件，关闭文件后再保存新版本。编辑下载的资源时创建独立快照，保留当前会话使用的缓存。

恢复在新目录校验并解包文件，保存恢复前备份，再以 Room 事务提交数据和待应用设置。DataStore 写入及任务重新调度成功后清除标记。中断后从标记继续。释放恢复锁后等待服务确认。激活失败与数据提交失败分别报告，旧会话和恢复前备份各自承担恢复职责。

## 界面与验证

主界面启动时先读取运行日志、检查核心文件及主进程退出记录。故障页可在配置库加载前展示。正常启动或用户选择继续后，应用恢复未完成的数据操作并迁移订阅。日志录制由独立前台服务控制，可跨越多次 VPN 启停。

[主界面](design/ui-information-architecture.md)采用 Material 3 自适应导航与分组标签。编排页使用列表详情布局。入口、反馈、主题和动效遵循[界面规范](UI_GUIDELINES.md)。服务是运行状态的来源，界面重建时读取已保存的选择和实时状态。

[设计目录](design/README.md)提供接口、数据流、异常处理及[测试矩阵](design/testing-strategy.md)。核心映射以[能力表](design/core-generators.md)为准。跨模块取舍与技术依据见[架构决策](decisions/README.md)。
