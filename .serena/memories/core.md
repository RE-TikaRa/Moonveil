# Core

- Android application module: `:app`; package/application id: `com.tikara.moonveil`.
- Entry point: `MainActivity` with native Compose UI.
- `core/clash` contains Mihomo core and External Controller interfaces.
- `MihomoControllerClient` keeps Controller HTTP requests, Bearer authentication, timeouts and HTTP errors inside `core/clash`.
- `core/model` contains cross-feature runtime and profile models.
- `core/vpn` contains the Android `VpnService` boundary and foreground-service lifecycle.
- Raw Clash/Mihomo profile files stay separate from generated runtime configuration.
- Architecture details and data boundaries: `docs/ARCHITECTURE.md`.
- Product capability targets: `docs/GOALS.md`.
- Profile persistence and screen state live under `core/profile` using Preferences DataStore and ViewModel.
- Toolchain and dependency pins: `mem:tech_stack`.
- Windows build and validation commands: `mem:suggested_commands` and `mem:task_completion`.
