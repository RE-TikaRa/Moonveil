# ADR-005 sing-box libbox runtime

## Status

Accepted

## Decision

Use the Android binding from [singbox-libbox/libbox-android 1.14.11](https://github.com/singbox-libbox/libbox-android/releases/tag/1.14.11). The corresponding [sing-box source](https://github.com/SagerNet/sing-box/tree/dd41fd809165ededc39f55d8017713cc7a223b30) is tagged `v1.14.11`. The release AAR has SHA-256 `a2b8e49ed9d1ac456dad1f0351fb00b6d0c5fc7472a275838481f21c42c571d2`.

[The version lock](../../gradle/core-versions.properties) drives the build. [The download task](../../scripts/build-libbox.ps1) checks the release asset before packaging. At initialization the application compares `Libbox.version()` with the configured version. Upgrades require reviewing the binding release, source revision, AAR digest, generated platform interface and device tests together.

## Platform contract

The [Android reference client](https://github.com/SagerNet/sing-box-for-android/blob/7c8204b4ae8dcb27b58c549ab5c37984d7703682/app/src/main/java/io/nekohasekai/sfa/bg/VPNService.kt) retains the descriptor returned by Android. Moonveil creates that descriptor in the common VPN service. Its platform callback returns the descriptor number. [libbox](https://github.com/SagerNet/sing-box/blob/v1.14.11/experimental/libbox/service.go) duplicates it for the core. The Android service closes its original after the command server closes the service.

[SingBoxLibboxRuntime](../../app/src/main/java/com/tikara/moonveil/core/engine/SingBoxLibboxRuntime.kt) starts the command server with the effective Android package lists. A command client receives logs. The authenticated Clash API supplies groups, modes, rules and connections. The platform checks the 9000-byte MTU, protects outbound sockets for VPN sessions, looks up connection owners and tracks changes to the underlying network.

## Rationale and alternatives

A desktop command can validate native JSON in host tests. The platform interface is needed for Android network changes, socket protection, app identities and VPN handoff. The released AAR supplies those bindings and requires a separate provenance check from the upstream Go tag.
