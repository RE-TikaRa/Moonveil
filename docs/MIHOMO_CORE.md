# Mihomo Android 核心

Moonveil 当前内置一个由 Mihomo Alpha 源码构建的 arm64 Android 核心，文件位于 `app/src/main/jniLibs/arm64-v8a/libmihomo.so`。

当前 APK 只面向 `arm64-v8a` 设备。其他 ABI 需要单独构建对应核心并加入相应的 `jniLibs` 目录。

核心以代理仅核心模式启动，运行目录位于应用私有目录。启动参数会指定：

- Mihomo home directory
- Profile YAML 文件
- `127.0.0.1:9090` External Controller

Profile 页面完成一次更新后，可以启动该核心进程。Controller 页面通过本地 HTTP API 读取代理组、规则、连接和日志。

## 构建来源

- 上游项目：[MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo)
- 分支：`Alpha`
- 构建平台：Android arm64
- 构建方式：纯 Go，`CGO_ENABLED=0`
- 构建标签：`with_gvisor`

示例命令如下，命令在 Mihomo 源码目录执行：

```powershell
$env:GOOS = "android"
$env:GOARCH = "arm64"
$env:CGO_ENABLED = "0"
go build -tags with_gvisor -trimpath -ldflags "-s -w" -o mihomo-android-arm64 .\main.go
```

Mihomo 代码使用 GPL-3.0。发行包和源码发布内容需要附带上游许可证、版权声明和对应源码提供方式。当前集成的许可证说明见 [THIRD_PARTY_LICENSES.md](../THIRD_PARTY_LICENSES.md)。

## 当前边界

当前核心进程支持代理仅核心模式，Go bridge 已提供 `moonveilStartTun` 接口接收 Android `VpnService` 文件描述符。`MoonveilVpnService` 仍需要在获得 VPN 授权后创建 TUN、设置地址和路由，并调用该接口完成完整流量接管。

仓库包含 `native/bridge` 和 `scripts/build-mihomo-bridge.ps1`，用于构建 Android arm64 的 Go bridge 与 JNI wrapper。构建脚本需要 Mihomo Alpha 源码、Go、Android NDK 和 CMake/Clang 工具链。
