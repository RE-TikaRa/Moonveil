# Conventions

- Kotlin uses official Kotlin formatting with four-space indentation.
- Compose screens stay in the UI layer and communicate with core contracts rather than concrete Mihomo or VPN implementations.
- Cross-feature data belongs under `core/model`; Mihomo abstractions belong under `core/clash`; Android network-service boundaries belong under `core/vpn`.
- User-visible text belongs in Android string resources. Keep navigation destinations as stable enum values with resource labels and Compose icons.
- Keep configuration files in their original Clash/Mihomo representation. Configuration processing should produce a separate runtime representation.
- Android resources use lowercase snake-case names. The Moonveil source icon is stored at `app/src/main/res/drawable-nodpi/moonveil_icon.png`.
- Version and dependency changes belong in the version catalog unless a module-specific reason requires otherwise.
