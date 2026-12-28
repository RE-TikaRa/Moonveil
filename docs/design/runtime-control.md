# Runtime control

[MoonveilVpnService](../../app/src/main/java/com/tikara/moonveil/core/vpn/MoonveilVpnService.kt) owns a serialized queue of start, stop, reload, restore and failure operations. [CoreRuntime](../../app/src/main/java/com/tikara/moonveil/core/engine/CoreRuntime.kt) starts and stops one session. Reloading goes through the service so that validation, VPN setup and recovery use the same path as switching profiles.

## Session transitions

```mermaid
stateDiagram-v2
    [*] --> Stopped
    Stopped --> Starting: Authorized request
    Running --> Starting: Switch or reload
    Starting --> Running: Candidate ready
    Starting --> Running: Previous session retained or reopened
    Starting --> Failed: No running session
    Running --> Failed: Unexpected exit
    Running --> Stopped: Stop or VPN revocation
    Failed --> Starting: New request
    Failed --> Stopped: Stop
```

`Starting` includes generation, native checks and startup. The activity obtains consent with [VpnService.prepare](https://developer.android.com/reference/android/net/VpnService#prepare(android.content.Context)) before requesting a TUN session. The service checks consent again. Permission denial leaves the prior session unchanged. A foreground notification is posted before lengthy work. A stop request uses its Android start ID to avoid stopping a later start.

The service emits `RuntimeStatus` with a state, optional session, start time and optional error. A failed switch can leave a running session with an error. A watcher associates an unexpected exit with the engine that emitted it. A late failure from a replaced engine cannot stop its successor. Starting a candidate and saving the request are both required for successful activation.

The last manual request and the automatic resume flag are distinct. An explicit stop or revocation clears the resume flag. Manual reconnect and the quick settings tile can still use the last request. Android process recreation uses the saved resume request. Boot additionally requires auto-start and valid VPN consent. Deleting a profile forgets its selection records and its last request.

## Android network boundary

| Concern | Implementation |
| --- | --- |
| Interface | [VpnService.Builder](https://developer.android.com/reference/android/net/VpnService.Builder) with MTU 9000, enabled address families and a DNS address per family. |
| Addresses | IPv4 uses `198.18.0.1/30` with DNS `198.18.0.2`. IPv6 uses `fd00:198:18::1/126` with DNS `fd00:198:18::2`. |
| LAN bypass | Exclude RFC 1918, IPv4 link-local, IPv6 ULA and link-local prefixes. Android 12 uses complementary positive routes. API 33 and above use `excludeRoute`. Retain a host route for the IPv6 VPN resolver. |
| Packages | Choose allow or deny mode. Remove Moonveil from the allow set and exclude it in deny mode. Reject an empty effective allow list. The package list uses launchable apps visible through Android package queries. |
| Local mode | Start only the selected core’s listeners and controller. A PAC file targets a selected loopback HTTP, mixed or SOCKS5 inbound. It bypasses localhost and loopback IPs. |

The [pipeline](../../app/src/main/java/com/tikara/moonveil/core/pipeline/ConfigGenerationPipeline.kt) computes the VPN package set before replacing a session. In local proxy mode, an empty VPN allow list does not prevent a local listener from starting. In TUN mode the app-wide allow or deny list replaces the corresponding document selection. With all apps selected, the document policy applies. The Android builder and libbox receive the same effective package sets.

The [network policy tests](../../app/src/test/java/com/tikara/moonveil/core/vpn/NetworkPolicyTest.kt) compare both Android routing forms using longest-prefix matching at the subnet boundaries, including the VPN resolver inside the IPv6 exclusion. Actual traffic routing and package visibility require a device.

Mihomo and sing-box use gVisor to handle TCP inside the tunnel. The system stack would send replies to the tunnel peer under Moonveil’s own UID, which Android routes outside the VPN. Each core has a distinct descriptor contract.

* **Mihomo** uses JNI. The listener owns a detached duplicate of the service descriptor. Mode changes call the embedded Go API. See [Mihomo on Android](../MIHOMO_CORE.md).
* **Xray** receives the descriptor through an Android local socket using descriptor passing. The service checks the peer UID. The [child bootstrap](../../native/xray/tun_android.go) sets `XRAY_TUN_FD` to the descriptor number in the child. [The Android TUN implementation](https://github.com/XTLS/Xray-core/blob/v26.12.22/proxy/tun/tun_android.go) duplicates it for reading. The process observes the parent pipe for shutdown.
* **sing-box** initializes libbox once. A command server starts the service and a command client streams logs. The platform adapter protects outgoing sockets, enumerates networks, resolves connection owners and registers a default-network monitor. [libbox](https://github.com/SagerNet/sing-box/blob/v1.14.11/experimental/libbox/service.go) duplicates the descriptor passed to `openTun`. The service disconnects the client, closes the server and unregisters the monitor before closing the Android descriptor.

## Controller contracts

[The runtime view model](../../app/src/main/java/com/tikara/moonveil/core/clash/MihomoRuntimeViewModel.kt) refreshes the selected page on demand. It cancels the preceding refresh and checks the session and page before publishing results.

| Data or action | Mihomo | sing-box | Xray |
| --- | --- | --- | --- |
| Readiness | Controller version | Binding version and controller version | gRPC stats and process version |
| Proxy selection | Clash API | Selector through Clash API | RoutingService override |
| Mode | JNI with Rule, Global or Direct | PATCH using the advertised mode list | Configuration routing |
| Delay | Individual probe or native health checks across the group’s providers | Individual probe | Observatory report when configured |
| Rules | Controller rule list | Controller rule list | RoutingService rule list |
| Traffic | Active connections and totals | Active connections and totals | Aggregate inbound counters |
| Close connection | One or all | One or all | Unavailable through this adapter |
| Managed resource updates | App repository and runtime provider API | App repository | App Geo resources |
| Logs | Streaming controller | CommandClient | Process output and logger restart |

Clash clients connect locally without an external proxy, use the session secret and reject redirects. The Xray adapter opens a short-lived gRPC connection through a private Unix socket. [ADR-006](../decisions/ADR-006-xray-grpc-controller.md) documents the services. The Android sing-box flow is described in [ADR-005](../decisions/ADR-005-sing-box-libbox-runtime.md).

## Android entry points

The service is private. The launcher offers start, stop and toggle actions alongside shortcuts to proxies, subscriptions and connections. An external activity intent can use the `com.tikara.moonveil.action.` prefix with `START_VPN`, `STOP_VPN`, `TOGGLE_VPN` or `RELOAD_VPN`. Moonveil uses the selected profile and asks Android for VPN consent when required.

Control requests require confirmation by default. On Android 14 and later, callers can opt into identity sharing with [ActivityOptions.setShareIdentityEnabled](https://developer.android.com/reference/android/app/ActivityOptions#setShareIdentityEnabled(boolean)). Moonveil offers persistent authorization when Android identifies the caller and its UID matches the installed package. A new intent delivered to a running activity requires Android 15 or later to identify its sender. Each grant covers one package and its current signing certificates. Unidentified requests still require confirmation. Grants stay on the device and can be revoked in application settings.

Notification permission uses the [Android 13 permission flow](https://developer.android.com/develop/ui/compose/notifications/notification-permission). The detail switch controls whether the foreground notification includes the configuration and core version. The system decides visibility. The notification action stops the service.

The [log recorder](../../app/src/main/java/com/tikara/moonveil/core/runtime/LogRecordingService.kt) has a separate foreground notification. Recording starts from the logs page and continues across connection changes. The notification opens the logs page and provides a stop action.
