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

The selected profile ID and current connection mode form the manual request. A separate flag permits automatic resume. Choosing an idle profile clears that flag. An explicit stop or revocation clears the resume flag. Manual reconnect and the quick settings tile can still use the last request. Service recreation and package replacement use the automatic restart setting. Boot uses the separate auto-start setting. Recovery requires a saved resume request and valid VPN consent for TUN. Deleting a profile forgets its selection records and its last request.

[Session compatibility](../../app/src/main/java/com/tikara/moonveil/core/runtime/CoreSessionStore.kt) allows two Mihomo sessions in the same mode to reuse the runtime. VPN also requires identical effective policies. An in-place reload reapplies the configuration, restores valid selector choices and restarts monitoring while preserving the connection start time. Other switches replace the engine. When generation fails, the old engine stays active. If activation fails after switching begins, the service tries to restart the previous session from its retained files.

## Android network boundary

| Concern | Implementation |
| --- | --- |
| Interface | [VpnService.Builder](https://developer.android.com/reference/android/net/VpnService.Builder) with MTU 9000, enabled address families and a DNS address per family. |
| Addresses | IPv4 uses `198.18.0.1/30` with DNS `198.18.0.2`. IPv6 uses `fd00:198:18::1/126` with DNS `fd00:198:18::2`. |
| LAN bypass | Exclude RFC 1918, IPv4 link-local, IPv6 ULA and link-local prefixes. Android 12 uses complementary positive routes. API 33 and above use `excludeRoute`. Retain a host route for the IPv6 VPN resolver. |
| Packages | The All apps setting retains the document policy. An app-wide allow or deny list replaces it. The picker includes installed apps with Internet permission and can show system apps. |
| DNS interception | The VPN advertises the virtual DNS addresses. Interception can cover all port 53 traffic or only requests to those addresses. |
| VPN HTTP proxy | Mihomo opens a separate loopback HTTP listener on a dynamic port. Other cores require an accessible HTTP or mixed listener. A separate VPN bypass option allows clients to bind outside the VPN. |
| Local mode | Start only the selected core’s listeners and controller. A PAC file targets a selected loopback HTTP, mixed or SOCKS5 inbound. It bypasses localhost and loopback IPs. |

The [pipeline](../../app/src/main/java/com/tikara/moonveil/core/pipeline/ConfigGenerationPipeline.kt) computes the VPN package set before replacing a session. In local proxy mode, an empty VPN allow list does not prevent a local listener from starting. In TUN mode an allow list must include a client other than Moonveil. For Mihomo, the app joins the allow list or is removed from the deny list. [SocketProtector](../../app/src/main/java/com/tikara/moonveil/core/engine/SocketProtector.kt) protects outbound sockets and resolves connection owners over a UID-checked local socket. Xray and sing-box exclude Moonveil from VPN routing. The libbox command server receives the same effective package lists as the Android builder.

The [network policy tests](../../app/src/test/java/com/tikara/moonveil/core/vpn/NetworkPolicyTest.kt) compare both Android routing forms using longest-prefix matching at the subnet boundaries, including the VPN resolver inside the IPv6 exclusion. Actual traffic routing and package visibility require a device.

The stack selection applies to Mihomo. Available values are `gvisor`, `system`, `mixed` and `mips`. The pipeline selects gVisor for sing-box TUN. Xray uses its own TUN implementation.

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

Clash clients connect without an external proxy, use the session secret and reject redirects. The shared endpoint is loopback-only. Mihomo field overrides may explicitly change its bind address. Wildcard binds map to loopback for the app’s own requests. The Xray adapter opens a short-lived gRPC connection through a private Unix socket. [ADR-006](../decisions/ADR-006-xray-grpc-controller.md) documents the services. The Android sing-box flow is described in [ADR-005](../decisions/ADR-005-sing-box-libbox-runtime.md).

### Group health checks

[The controller](../../app/src/main/java/com/tikara/moonveil/core/clash/MihomoControllerClient.kt) checks Mihomo’s same-named compatible provider and the providers selected by `use` or inclusion flags concurrently. Each request allows for batches of ten probes, the provider timeout and extra test URLs. The group URL takes precedence over the provider’s test URL. URL-specific delay history reflects HTTP status mismatches. A nested group contributes its current exit. Remaining targets without a configured check use individual probes. Testing all nodes expands groups, omits built-ins and deduplicates leaf names.

## Android entry points

The service is private. The launcher offers start, stop and toggle actions alongside shortcuts to proxies, subscriptions and connections. An external activity intent can use the `com.tikara.moonveil.action.` prefix with `START_VPN`, `STOP_VPN`, `TOGGLE_VPN` or `RELOAD_VPN`. Moonveil uses the selected profile and asks Android for VPN consent when required.

Control requests require confirmation by default. On Android 14 and later, callers can opt into identity sharing with [ActivityOptions.setShareIdentityEnabled](https://developer.android.com/reference/android/app/ActivityOptions#setShareIdentityEnabled(boolean)). Moonveil offers persistent authorization when Android identifies the caller and its UID matches the installed package. A new intent delivered to a running activity requires Android 15 or later to identify its sender. Each grant covers one package and its current signing certificates. Unidentified requests still require confirmation. Grants stay on the device and can be revoked in application settings.

[MainActivity](../../app/src/main/java/com/tikara/moonveil/MainActivity.kt) also accepts the CMFA prefix `com.github.metacubex.clash.meta.action.` with `START_CLASH`, `STOP_CLASH` and `TOGGLE_CLASH`. Both toggle actions resolve to start or stop based on the active session. The same confirmation rules apply to launcher controls. Page shortcuts only navigate.

The quick settings tile uses the stored selection. A missing request or missing VPN consent makes an idle tile unavailable. Long-pressing the tile opens settings. The launcher alias also declares the Android TV category. With the icon hidden, supported dialers can open settings via `*#*#66668345#*#*`. [SettingsReceiver](../../app/src/main/java/com/tikara/moonveil/SettingsReceiver.kt) checks the secret-code action and exact URI.

Notification permission uses the [Android 13 permission flow](https://developer.android.com/develop/ui/compose/notifications/notification-permission). The detail switch controls whether the foreground notification includes the configuration and core version. The system decides visibility. The VPN notification action stops the session. When dynamic notifications or visible traffic counters need samples, the service reads totals about once per second while the screen is interactive. It resets the rate baseline after screen-off intervals.

The [log recorder](../../app/src/main/java/com/tikara/moonveil/core/runtime/LogRecordingService.kt) has a separate foreground notification. Recording starts from the logs page and continues across connection changes. The notification opens the logs page and provides a stop action.
