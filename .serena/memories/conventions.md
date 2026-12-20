# Conventions

- Kotlin uses official Kotlin formatting with four-space indentation.
- Compose screens stay in the UI layer and communicate with core contracts rather than concrete Mihomo or VPN implementations.
- Cross-feature data belongs under `core/model`; Mihomo abstractions belong under `core/clash`; Profile persistence and state belong under `core/profile`; Android network-service boundaries belong under `core/vpn`.
- User-visible text belongs in Android string resources. Keep navigation destinations as stable enum values with resource labels and Compose icons.
- UI must follow Google Material 3 and Material 3 Expressive. Use AndroidX official components, tokens, adaptive navigation, icons and MotionScheme.
- Do not draw custom components or write custom UI effects. Avoid Canvas, Path, DrawScope, custom vectors, inline SVG, hand-drawn icons and custom animation implementations.
- Third-party UI libraries may provide behavior-only primitives when needed. Their visual layer must use Material 3 tokens, and no third-party visual theme replaces Material 3.
- Profile metadata is persisted through Preferences DataStore and exposed to Compose through a ViewModel StateFlow.
- Keep configuration files in their original Clash/Mihomo representation. Configuration processing should produce a separate runtime representation.
- Android resources use lowercase snake-case names. The Moonveil source icon is stored at `app/src/main/res/drawable-nodpi/moonveil_icon.png`.
- Version and dependency changes belong in the version catalog unless a module-specific reason requires otherwise.
