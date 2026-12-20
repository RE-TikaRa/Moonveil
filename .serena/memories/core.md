# Core

- Android application module: `:app`; package/application id: `com.tikara.moonveil`.
- Entry point: `MainActivity` with native Compose UI.
- `core/clash` contains Mihomo core and External Controller interfaces.
- `core/model` contains cross-feature runtime and profile models.
- `core/vpn` contains the Android `VpnService` boundary and foreground-service lifecycle.
- Raw Clash/Mihomo profile files stay separate from generated runtime configuration.
- Architecture details and data boundaries: `docs/ARCHITECTURE.md`.
- Toolchain and dependency pins: `mem:tech_stack`.
- Windows build and validation commands: `mem:suggested_commands` and `mem:task_completion`.
