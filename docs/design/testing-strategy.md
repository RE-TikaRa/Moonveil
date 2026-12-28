# Testing strategy

## Build and execution

Run the root Gradle wrapper in the Android build environment described in the [project README](../../README.md).

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug assembleDebugAndroidTest lintDebug
```

The [manual Android workflow](../../.github/workflows/android.yml) builds both ABI packages, compiles the instrumentation APK and runs JVM tests and lint. Windows host traffic checks and device tests run separately. Check the workflow’s commit before comparing artifacts. A local debug build and a CI build can have different signing certificates. Preserve the original signing key when testing an in-place upgrade.

Use a dedicated device with the APK matching its primary ABI. ARM translation on x86_64 can reject Go instructions even when installation succeeds. Before running `.\gradlew.bat connectedDebugAndroidTest`, connect only the dedicated test device, grant Moonveil VPN access and disconnect any active VPN. [VpnStackTest](../../app/src/androidTest/java/com/tikara/moonveil/core/VpnStackTest.kt) starts a temporary VPN for each stack and restores the previous connection preference.

For a selected device, use the serial from `adb devices -l` and the correct ABI. The following example runs the regular suite on an x86_64 emulator with VPN consent already granted. The optional live-subscription test skips when no cache filename is supplied. Run only on a dedicated test installation. The tests exercise configuration writes, grants and live service transitions.

```powershell
$serial = 'emulator-5554'
adb -s $serial install -r app/build/outputs/apk/debug/app-x86_64-debug.apk
adb -s $serial install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s $serial shell am instrument -w com.tikara.moonveil.test/androidx.test.runner.AndroidJUnitRunner
```

Check the runner’s final result and skipped cases. The ADB process exit code alone cannot confirm successful assertions.

[SubscriptionSmokeTest](../../app/src/androidTest/java/com/tikara/moonveil/core/SubscriptionSmokeTest.kt) runs only when the instrumentation argument `subscription` names a file in the app’s private cache containing a subscription URL. Pass only the file name to the runner. Keep the URL out of shell history, screenshots and logs. This test expects the app-wide routing mode to be All. It saves a dedicated profile with an allow list containing the Android shell. The Mihomo runtime also admits Moonveil. The saved profile and node selection remain on the device. A successful probe establishes connectivity for those clients only. It probes nodes against Google’s HTTP 204 endpoint, refreshes the subscription and checks the selected node after switching to VPN. Wait for Android’s VPN network callback before testing traffic through the default network.

For Windows [host integration tests](../../app/src/hostTest/kotlin/com/tikara/moonveil/core/CoreTrafficTest.kt), add `-PhostChecks` to the root build command. The native build prepares the three Windows executables in the JVM temporary directory alongside the Android build. The tests allocate loopback ports, generate and check each configuration, start the real core, observe local proxy requests and query the controller. The same traffic sequence runs after native reimport. The tests stop their processes before returning.

Record the build revision, pinned core versions, ABI, API, mode, network family and observed outcome. Distinguish compilation, parser success, controller readiness, actual traffic and system VPN routing. Absence of a device or a compatible server leaves the corresponding result unverified.

## Android regression coverage

| Suite | What the assertions establish |
| --- | --- |
| [AndroidIntegrationTest](../../app/src/androidTest/java/com/tikara/moonveil/core/AndroidIntegrationTest.kt) | Installed cores, recognized launcher actions, caller identity and revocation, Geo verification, selector stream closure, time zones, Fake-IP persistence, listener release, age, QuickJS and Room migrations |
| [SubscriptionIntegrationTest](../../app/src/androidTest/java/com/tikara/moonveil/core/SubscriptionIntegrationTest.kt) | Source changes, identical payloads, age metadata, QR and link decoding, offline resources, mixed group checks, external edits, directory operations and snapshot recovery |
| [VpnStackTest](../../app/src/androidTest/java/com/tikara/moonveil/core/VpnStackTest.kt) | One test exercises gVisor, System, Mixed and Mips by default. It verifies TCP routing, reload, system proxy behavior and recording across connection changes. |
| [HomeInteractionTest](../../app/src/androidTest/java/com/tikara/moonveil/ui/home/HomeInteractionTest.kt) | Profile choice, mode changes, error recovery, editable subscription forms, an external source activity and simulated startup faults |
| [EditorInteractionTest](../../app/src/androidTest/java/com/tikara/moonveil/ui/config/EditorInteractionTest.kt) | Draft retention, disabled saves, redacted errors and rule creation from connections |
| [OverrideInteractionTest](../../app/src/androidTest/java/com/tikara/moonveil/ui/settings/OverrideInteractionTest.kt) | Mihomo field editing and separation of the shared DNS page from Mihomo overrides |

The offline fixture uses unavailable loopback download URLs with fresh profiles. Verify both GeoIP modes, domain and ASN rules, and extraction of `geo/geosite/cn.mrs` into the profile cache. The mixed-group fixture uses local HTTP proxies with different expected statuses. Check the nested exit, individual provider URLs, `include-all` and the refreshed per-URL histories.

## Model and persistence

* Round-trip all variants, UUID references, Unicode, absent optional fields and nested boolean expressions. Reject missing IDs, stale revisions, cycles, conflicting ports, conflicting package policies and malformed prefixes. Compare conjunction semantics independently of JSON object key order. Preserve list, rule and hop order exactly.
* Upgrade documents from each supported schema. Keep IDs and raw bytes, isolate newer schemas and recover a readable historical version. For Room, create on-disk databases with each prior schema and representative rows, open via the production migrations, verify the resulting schema and read every row. Force a duplicate revision in a transaction and verify the old head remains unchanged.
* Migrate URL and file profiles, including missing source files and a conflicting local document. Interrupt after the Room commit and before the DataStore flag. Relaunch and verify one revision per migrated profile. Deny a persisted file permission and verify that the previously validated snapshot still starts.
* Exercise subscription changes, identical responses, invalid content, stale downloads, cancellation and failed core startup. Check job reconciliation after edits and restore. For providers, test 304 with and without a local file, changed content with an identical URL, malformed data, history selection and deletion while referenced.
* Apply object patches, null removal and array replacement. Verify the exact [stage order](config-pipeline.md) with noncommuting edits. Test QuickJS mutation, explicit return, Unicode, a frozen context, rejection of asynchronous results, memory and output limits, interruption and a fresh invocation after an exception. Test age with an independent recipient, wrong identity and truncated input.

## Cross-core behavior

Use one graph containing a loopback mixed listener, two local HTTP test proxies that report their own identities, a selector, a chain and a nested rule tree. Use a local HTTP origin and synthetic hostnames. Assign distinct ports and private configuration directories. Keep the origin and proxies independent of the device's Internet connection. Capture the actual order of requests at the proxies.

1. Generate with each target and assert supported mappings, required partial acknowledgements and field-specific refusals against the [matrix](core-generators.md). Compare native JSON structurally. Normalize generated IDs to their fixture names only for comparison.
2. For independent Windows checks, the complete [core build script](../../scripts/build-core-binaries.ps1) accepts `-HostChecks`. Run Mihomo `-t -d <directory> -f <file>`, Xray `run -test -config <file>` and sing-box `check -c <file>`. Repeat with exported bundles extracted to a different directory. Use Android `Libbox.checkConfig` for the packaged binding.
3. Start each core with an isolated local controller. Exercise the nested child, parent remainder, unrelated default and blocked route. Require the expected proxy or origin to record the request. A rejected request must never reach the origin. Verify a two-hop chain by observing both proxies in order.
4. Select another group member and send a fresh connection. Exercise direct and global mode where advertised. Check the Xray balancer override with and without a previous selection. Rename a group, restart and remove the chosen member. No selection may cross profiles.
5. Test HTTP, SOCKS and mixed listener accounts with accepted and rejected credentials. Check available counters on a second snapshot, rule labels and connection closure. Use Xray aggregate counters and tags. Repeat the traffic cases after reimporting the native output.
6. Use controlled endpoints for TLS, REALITY, ECH, WebSocket and gRPC, WireGuard, DNS detours, provider updates and Geo matches. Require an actual handshake or DNS response for an interoperability claim. Parser acceptance alone covers syntax.

## Android device matrix

| Surface | Cases | Observable result |
| --- | --- | --- |
| Android 12 and 12L, API 31–32 | Positive routes, LAN bypass, IPv6 VPN DNS | Local subnets bypass the VPN and the DNS host remains reachable |
| Android 13–14, API 33–34 | Excluded routes, notification permission, foreground service | Denial leaves VPN consent independent, notification action stops the active session |
| Android 15–17, API 35–37 | Boot policy, background limits, 16 KiB pages, process recreation | Native libraries load, explicit stop persists, only authorized sessions resume |
| Arm64 and x86_64 phones, tablets and foldables | Compact and expanded windows, tabletop, rotation, split screen | Navigation and selected document survive resizing, controls remain accessible |
| TV and launcher integration | D-pad navigation, launcher action limits, hidden icon, tile long press and a compatible dialer | Verify focus, back behavior and actual settings launch in addition to package resolution |
| IPv4, IPv6, dual stack | Wi-Fi and cellular transitions, UDP, TCP, DNS, LAN exclusions | Traffic uses the expected family and owner, loopback services remain reachable |

For each core, grant and deny VPN permission, revoke it while running, then repeat start, reload, switch and stop. Validate the TUN descriptor under the actual Android process model. Verify traffic from one allowed and one excluded app with controlled endpoint receipts. Check for leaked descriptors, stale controllers and duplicate interfaces. Force a startup failure after the old runtime has stopped, verify that the old session can be reopened and that a failed recovery is visible.

To exercise external control from a separate UID, select a local proxy profile and launch `com.tikara.moonveil.test/com.tikara.moonveil.ControlCallerActivity` with the `com.tikara.moonveil.action.START_VPN` action from ADB. Grant persistent access, then send `com.tikara.moonveil.action.STOP_VPN` through the same activity. On Android 15 and later the second request should stop the session without a prompt. Revoke access in application settings and verify that the next request asks again. A request from the shell to MainActivity must still require confirmation.

Exercise both QR formats with a physical camera. Verify framing after rotation, permission denial, successful decoding, cancellation and camera release on backgrounding. Test the external source activity separately from install-link handling. A decoded image fixture does not exercise the camera.

Check long-running sessions with the screen off and through Wi-Fi and cellular transitions. Record network changes, session continuity, DNS and traffic observations separately. Verify notification actions with and without notification permission. Test large fonts, TalkBack, keyboard focus, file pickers, dynamic color and theme changes. Review diagnostics for sensitive text before export.

## Backup and failure injection

Round-trip repeated content, multiple revisions, optional preferences and resource histories. Reject missing or unexpected ZIP members, duplicate revisions, incorrect digests, low space and incompatible versions. Verify that the prior library remains usable after failures before commit. Interrupt after commit and confirm pending preferences and jobs recover once. Exercise a missing active profile, a successful switch, a rejected switch and a timeout. Retain the pre-restore archive.

Use an isolated WebDAV collection and a separate single-file URL. Verify create, fetch, history, download, settings selection and restore. Exercise missing and empty indexes, conditional writes with competing clients, failed authentication, redirects, server errors, timeouts and interrupted uploads. The UI must report the failed operation and preserve the local backup. Record the server implementation and ETag behavior when claiming interoperability.
