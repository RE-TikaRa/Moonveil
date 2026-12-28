# UI information architecture

[MainActivity](../../app/src/main/java/com/tikara/moonveil/MainActivity.kt) hosts a Material 3 adaptive navigation suite. Profiles and Tools each retain their selected tab. The suite chooses a bar for compact windows and tabletop posture, and a rail for wider windows. When the suite selects a rail and the width reaches the official large breakpoint, it displays a permanent drawer. The list-detail navigator handles pane changes.

[MoonveilTheme](../../app/src/main/java/com/tikara/moonveil/ui/theme/Theme.kt) uses MaterialExpressiveTheme, including the official motion scheme, component shapes and typography. With dynamic color disabled it uses the expressive light palette or the Material dark palette. See [UI guidelines](../UI_GUIDELINES.md) and [ADR-007](../decisions/ADR-007-material3-adaptive-ui.md).

| Destination | Tabs and actions |
| --- | --- |
| Home | Connection status, profile selection, VPN or local proxy mode, connect, disconnect, reload, PAC export |
| Proxies | Group tabs, member selection, routing mode, search, sorting, column count and latency |
| Profiles | All profiles, Subscriptions, App routing |
| Tools | Connections, Rules, Providers, Logs, Diagnostics |
| Settings | Application settings, Network, DNS, Mihomo overrides, Meta features, controller, transformations, backups and help |

## Startup and Home

A missing core file, main-process crash or ANR can open [startup diagnostics](connections-and-diagnostics.md) before the library loads. Users can inspect recent redacted logs, request diagnostics or continue into the app. An installation issue also shows device architectures and the project builds link.

Home offers subscription and file import actions when the library is empty. Successful imports return to Home without starting a proxy or VPN session. The app selects a newly imported profile only while disconnected. An active session takes precedence over the stored selection. The mode is locked while starting or connected. Choosing another ready profile from Home during a session requests an immediate switch in the current mode. Android requests VPN consent when required.

## Configuration

The profile library uses a navigable list-detail scaffold. Subscription and file import are primary actions. The import dialog chooses the native configuration core. Profile creation, age key generation and sorting are in the library menu. Search matches titles and graph node names. It does not scan native snapshot text. Name and recent-update sorting are view preferences. A corrupt head opens its history independently. The history query reads revision numbers and timestamps. Restore creates a new revision.

A graph editor exposes nodes, outbounds, rules, inbounds, shared accounts, DNS, resources, merges, scripts and history. Adding a node creates a proxy outbound. If the rule list is empty, the new outbound becomes the default route. Changing an existing proxy's target preserves its ID. References can be inspected before deletion. Group members are selectable by name and chain order is shown numerically.

The rule list expands or collapses child branches. Moving rules respects sibling scope and keeps defaults last. The condition editor supports nested conjunctions and disjunctions. Its fields depend on the selected type. Inbound, user and provider references use choices from the document. The selected core and field path identify unsupported mappings, which block generation. A partial result presents its reason and a capability acknowledgement.

Native profile details group files, transformations and history. Original text, graph JSON and editable attachments open in a full-window editor. The [files page](../../app/src/main/java/com/tikara/moonveil/ui/config/ProfileFiles.kt) supports browsing, replacement, export and versioned directory changes. Editing a downloaded provider creates an attachment. Automatic caches do not offer rename or delete. A graph copy applies enabled document transformations to the native source and requires a profile without attachments.

### Subscription forms

The form accepts a URL or a file selected through the system picker. A blank remote name uses the host. Advanced options include the update interval, source type, age identity, User-Agent and downloading through a running local proxy. Source cards expose update or initial download. Their menu includes editing the source, editing downloaded content, sharing remote URLs and deletion when available.

Changing the source, identity or request options validates the replacement before saving. Errors keep the form open. Dismissing an edited form offers to keep editing or discard changes. [Subscription management](resource-management.md) describes metadata-only refreshes and server intervals.

Sharing offers a raw URL or a Clash install link containing the name, URL and target core. The scanner uses a full-screen CameraX preview with `FIT_CENTER` and releases the camera when paused. Users can also choose an image or launch a source app and inspect its Android app details. Both `clash://install-config` and `clashmeta://install-config` open the import form. A file request requires a fresh file selection.

### App routing

Profiles and Network settings open the same [routing page](../../app/src/main/java/com/tikara/moonveil/ui/access/AppAccessScreen.kt). Search by label or package and sort by name, package, install time or update time. Selected packages appear first. Bulk selection, clearing and inversion operate on visible results. Clipboard import accepts one package per line and replaces the selection only when the list is nonempty and every package is recognized. Bulk changes support undo. An active VPN offers an apply action that reloads the profile.

## Runtime and tools

Status comes from the running service. A failed switch can display the prior running core plus the new error. Starting TUN uses the Android permission activity. Reconnect uses the saved request. Proxy group views expose the selected member, applicable mode choices and measured delays when supported. Mihomo and sing-box offer manual delay tests. Mihomo group checks include nested exits and can use provider-specific probes. All-node testing expands and deduplicates members. Xray exposes balancer selection and available Observatory measurements. The proxy grid offers one to three columns.

Connections open a detail dialog with traffic, addresses, transport, application or process information when supplied, rule and chain. Xray shows counters and handler counts only. The rule editor can propose conditions from available connection fields. A new rule goes first. A convertible native profile produces a separate graph. Before saving, the pipeline resolves local resources, checks the generated file with the selected core and compares the live session and current revision. See [connections and diagnostics](connections-and-diagnostics.md).

The Providers tab separates Mihomo’s running proxy and rule providers from managed downloads with version history. The logs page can start an independent recording before connecting, stop it from the app or its notification, review saved captures and export filtered entries.

## Settings and system entry points

The Network page enables VPN-specific controls while disconnected with VPN mode selected. The shared DNS page shows cross-core defaults and the current Mihomo DNS summary. The Mihomo overrides page groups the 17 DNS fields with their policy controls. Clearing that page resets its DNS fields and leaves shared DNS preferences intact. The Meta features page includes process lookup, traffic sniffing, Geo imports and age keys. Application settings control theme, dynamic color, notifications, icon visibility, restarts and revocation of trusted callers.

Backup restore confirms library replacement and whether to restore settings. A WebDAV directory provides history. A single file URL addresses one archive. Runtime confirmation errors are distinct from archive validation failures.

The [launcher](../../app/src/main/res/xml/shortcuts.xml) declares toggle, start, stop, proxies, subscriptions and connections. The launcher decides which shortcuts are visible. Unidentified external control requests require confirmation. The quick settings tile uses the selected profile. See [runtime control](runtime-control.md) for app grants and alternate settings entry points.

## Accessibility and localization

Buttons and icons need localized action labels. Errors need readable text, independent of color. Secure fields mask dedicated password and secret inputs. Subscription URLs, multiline authentication overrides, raw text and QR images can expose credentials. Long forms scroll, and tab selection follows official Material interaction and motion. A QR code uses an image with a text description. Test large font sizes, TalkBack focus order, resizing and restored selection with both compact and expanded panes.

The base resource set is Simplified Chinese. English uses the matching [localized strings](../../app/src/main/res/values-en/strings.xml). Android 13 and above use the [per-app language menu](https://developer.android.com/guide/topics/resources/app-languages) with the supported locales in [locale_config.xml](../../app/src/main/res/xml/locale_config.xml). Android 12 follows the system locale. Localized resources preserve format arguments. Technical messages from validators and native cores can retain their original language, field names and error codes. Protocol names, stored profile names, URI schemes and core API identifiers remain stable.
