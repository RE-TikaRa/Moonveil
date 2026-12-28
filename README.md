<h1 align="center">
  <img src="app/src/main/res/drawable-xxxhdpi/moonveil_banner.png" alt="Moonveil" width="512">
</h1>

<p align="center">
  Android 12+ 多核心代理客户端<br>
  <strong>Mihomo</strong>　·　<strong>Xray</strong>　·　<strong>sing-box</strong>
</p>

<p align="center">
  <a href="https://github.com/RE-TikaRa/Moonveil/actions/workflows/android.yml"><strong>下载 APK</strong></a> ·
  <a href="#第一次连接">快速上手</a> ·
  <a href="#给一个域名开个例外">分流示例</a> ·
  <a href="#自行构建">自行构建</a> ·
  <a href="docs/design/README.md">开发文档</a>
</p>

同一个浏览器，查资料走代理，打开家里的相册走直连。游戏则留在 VPN 之外。

在 Moonveil 里，**应用分流**决定哪些应用进入 VPN，**路由规则**决定其中每条连接走哪个出口。使用 Mihomo 或 sing-box 时，点开连接还能看到它命中了哪条规则、经过哪些节点。

## 第一次连接

登录 GitHub 后，在 [GitHub Actions](https://github.com/RE-TikaRa/Moonveil/actions/workflows/android.yml) 打开最近一次成功的构建，从 **Artifacts** 下载调试包。多数 Android 手机选 `app-arm64-v8a-debug.apk`，x86_64 模拟器选 `app-x86_64-debug.apk`。

首次打开 Moonveil，在首页选择「添加订阅」或「导入配置文件」。订阅可以粘贴链接、扫码、从图片识别，也可以由其他应用提供。

| 配置格式 | 选择核心 |
| --- | --- |
| Clash / Mihomo YAML | Mihomo |
| VMess、Shadowsocks 节点列表，支持明文和 Base64 | Mihomo |
| Xray 原生 JSON | Xray |
| sing-box 原生 JSON | sing-box |

在首页选好模式，点「连接」。

- **VPN**　首次连接需 Android 授权。可以按应用选择代理范围。
- **本地代理**　在其他应用里填入首页显示的代理地址，也可以导出 PAC。

连上后打开「节点」。使用 Mihomo 时可以先点「本组测速」，按延迟排序，再选择出口。

> [!TIP]
> 只想代理浏览器，可以在「配置 → 应用分流」选择「允许列表」，勾选浏览器。VPN 已经连接时，点「重新连接并应用分流」。

## 给一个域名开个例外

假设相册的地址是 `photos.example.org`，其余流量都交给 `PROXY` 组。用 Mihomo 的规则语法表示，只需在默认规则前加一行。

```diff
 rules:
+  - DOMAIN,photos.example.org,DIRECT
   - MATCH,PROXY
```

自己维护配置时，可以从连接详情添加规则。想让节点继续跟着订阅更新，可以给原订阅加一段脚本。

### 从连接详情添加

1. 在规则模式下打开相册，进入「工具 → 连接」，搜索相册域名。
2. 点开连接卡片，选择「添加分流规则」。将「完整域名」填为 `photos.example.org`，在「转发到」里选「直连」。
3. 保存后，新规则排在最前。重新打开相册，刷新连接列表，查看新连接的出口。

已有的编排配置会生成新版本。使用原生配置时，Moonveil 会尝试另存并启用**编排副本**。副本独立于原订阅，后续订阅更新只写入原配置。带有关联文件的配置无法转换。

### 让规则跟着订阅更新

在「配置 → 全部配置」里选中原来的 Mihomo 订阅，打开「合并与脚本 → 添加脚本」。脚本名可填「相册直连」，代码中的域名换成相册的实际地址。

```js
config.rules = ["DOMAIN,photos.example.org,DIRECT", ...(config.rules ?? [])]
```

保存并启用脚本后，在首页连接或重载这份订阅。每次生成运行配置时，Moonveil 都会在最新的规则列表前插入这一条。脚本只作用于这份订阅，原文保持不变。[脚本说明](docs/design/script-system.md)

## 常用操作

<details>
<summary><strong>节点测速与切换</strong></summary>

Mihomo 切换节点时，只关闭代理链经过该组的连接。「本组测速」检查当前层成员，遇到嵌套组时测试它的当前出口。「全部测速」展开各组并去重，完成后可单独重测失败节点。

断开后，可在「设置 → 网络设置」启用 VPN 模式，选择 Mihomo 的 gVisor、System、Mixed 或 Mips 协议栈。

</details>

<details>
<summary><strong>用同一份编排配置切换核心</strong></summary>

在「配置 → 全部配置」的更多菜单中选择「新建编排配置」。添加节点后，Moonveil 会创建对应的代理出站。还没有规则时，第一个节点会成为默认出口。

点配置详情里的核心名称，可以切换生成目标。比如，Mihomo 支持按顺序故障转移，Xray 和 sing-box 无法保留这一行为。编辑器会指出需要调整的字段。[三核心能力对照](docs/design/core-generators.md)

</details>

<details>
<summary><strong>DNS 设置与复写</strong></summary>

- 「设置 → DNS 设置」管理跨核心默认值，显示当前 Mihomo 会话的增强模式、上游和分流策略数。
- 「设置 → 复写设置 → DNS」集中管理 17 个 Mihomo 字段，支持按 `nameserver-policy` 等字段名搜索。「不修改」沿用原值，清空列表则覆盖原列表。
- 「使用内置」启用内置 Fake-IP 策略。「清空复写」会清除复写页上的所有改动，包括 DNS 字段，跨核心默认值仍保留。
- 「设置 → Meta 特性设置」提供进程识别、流量嗅探、Geo 文件和 age 密钥助手。

</details>

<details>
<summary><strong>订阅与离线规则</strong></summary>

新建订阅时，更新周期留空可采用服务端建议，填 `0` 仅手动更新。更换来源后先校验内容，失败时保留上次可用的配置。两条以上远程订阅可在「配置 → 订阅」中全部更新。

Mihomo 随包提供 GeoIP、GeoSite、ASN 和 BundleMRS。规则集可以用 `path-in-bundle` 指向包内文件。离线启动还需提前保存配置和其他远程依赖。

系统文件选择器可访问原文、关联文件和原文引用的已下载代理集与规则集。远程订阅原文在文件选择器中只读。编辑下载的资源会生成独立快照，重载后生效。配置详情里的「历史版本」可以找回之前的内容。[文件与资源](docs/design/resource-management.md)

</details>

<details>
<summary><strong>快捷方式与自动化</strong></summary>

长按桌面图标可请求连接、停止或切换。外部请求默认需要确认，可逐个授权应用，在「设置 → 应用设置」撤销。系统无法识别调用方时仍需确认。[自动化接口](docs/design/runtime-control.md)

隐藏图标后，可长按快捷设置中的 Moonveil 磁贴，或在支持的拨号器中输入 `*#*#66668345#*#*` 打开设置。

</details>

<details>
<summary><strong>日志与备份</strong></summary>

排查启动问题时，可以先在「工具 → 日志」开始录制，再连接、断开或重试。整个过程保存在同一份记录里。上次运行异常退出或安装缺少核心文件时，启动页会提供故障信息和诊断入口。

「设置 → 备份与同步」支持本地备份和 WebDAV。每日自动备份保存在本机，上传需手动发起。[备份与恢复](docs/design/data-migration.md)

本机和 CI 的调试签名可能不同，换安装包来源前请先导出备份。

</details>

> [!IMPORTANT]
> 订阅二维码可能包含访问令牌。单份配置可用 age 加密导出，完整备份 ZIP 仍含明文配置和节点凭据。分享日志或诊断报告前，请检查其中的域名、IP 和应用信息。[隐私政策](PRIVACY.md)

## 自行构建

[Android 工作流](.github/workflows/android.yml)使用 Windows x64、PowerShell 7、Git、Go 1.27、JDK 21、Android SDK 37.2 和 NDK。构建脚本通过 `ANDROID_HOME` 或 `ANDROID_SDK_ROOT` 定位 SDK。

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug assembleDebugAndroidTest lintDebug
```

首次构建会下载[核心源码与 libbox](gradle/core-versions.properties)、Go 模块和[离线数据](gradle/geo.properties)。两个架构的主 APK 位于 `app/build/outputs/apk/debug/`。加上 `-PhostChecks` 可运行三个核心的 Windows 回环流量测试。Android 设备测试需[单独运行](docs/design/testing-strategy.md)。

[产品目标](docs/GOALS.md) · [系统架构](docs/ARCHITECTURE.md) · [Mihomo 核心](docs/MIHOMO_CORE.md) · [架构决策](docs/decisions/README.md) · [界面规范](docs/UI_GUIDELINES.md)

## 许可

Moonveil 原创代码采用 [Apache License 2.0](LICENSE)。各核心和离线数据遵循[第三方许可](THIRD_PARTY_LICENSES.md)。

[NOTICE](NOTICE) · [用户许可](EULA.md) · [服务条款](TERMS.md) · [免责声明](DISCLAIMER.md)
