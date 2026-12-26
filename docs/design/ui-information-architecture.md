# UI information architecture

[MainActivity](../../app/src/main/java/com/tikara/moonveil/MainActivity.kt) hosts a Material 3 adaptive navigation suite. Each main destination retains its selected tab. The suite chooses a bar for compact windows and tabletop posture, and a rail for wider windows. When the suite selects a rail and the width reaches the official large breakpoint, it displays a permanent drawer. The list-detail navigator handles pane changes.

[MoonveilTheme](../../app/src/main/java/com/tikara/moonveil/ui/theme/Theme.kt) uses MaterialExpressiveTheme, including the official motion scheme, component shapes and typography. With dynamic color disabled it uses the expressive light palette or the Material dark palette. See [UI guidelines](../UI_GUIDELINES.md) and [ADR-007](../decisions/ADR-007-material3-adaptive-ui.md).

| Destination | Tabs and actions |
| --- | --- |
| Home | Status, current session, reconnect, VPN permission, PAC export, proxy groups, rule list |
| Configuration | Document studio, subscription sources, application allow or deny policy |
| Tools | Connections, resource management, logs, diagnostics, settings and backups |

## Configuration

The studio uses a navigable list-detail scaffold. Search matches the document title and node names. Name and recent-update sorting are view preferences. A corrupt head opens its history independently. The history query reads revision numbers and timestamps. Restore creates a new revision.

A graph editor exposes nodes, outbounds, rules, inbounds, shared accounts, DNS, resources, merges, scripts and history. Adding the first node creates a proxy and a default route if the rule list is empty. Changing an existing proxy's target preserves its ID. References can be inspected before deletion. Group members are selectable by name and chain order is shown numerically.

The rule list expands or collapses child branches. Moving rules respects sibling scope and keeps defaults last. The condition editor supports nested conjunctions and disjunctions. Its fields depend on the selected type. Inbound, user and provider references use choices from the document. The selected core and field path identify unsupported mappings, which block generation. A partial result presents its reason and a capability acknowledgement.

Native documents offer an original-text editor, a separate normalized copy, transformations, export and history. Conversion applies enabled document patches and scripts once to the original format. Application settings remain global. The source remains a distinct subscription or local file. A subscription without a snapshot can be updated before starting. The file picker uses the Storage Access Framework. Subscription QR codes encode a URL, display name and core. Both supported install schemes display the source host and core for confirmation before downloading.

## Runtime and tools

Status comes from the running service. A failed switch can display the prior running core plus the new error. Starting TUN uses the Android permission activity. Reconnect uses the saved request. Proxy group views expose the selected member, applicable mode choices and measured delays when supported. Unselectable groups must not advertise a working manual override.

Connections open a detail dialog with traffic, addresses, transport, application or process information when supplied, rule and chain. The rule editor can propose conditions from these fields. Before saving, the pipeline resolves local resources, checks the generated file with the selected core and compares the live session and current revision. See [connections and diagnostics](connections-and-diagnostics.md).

Resource management separates core-managed providers from versioned local downloads. The settings page includes search, theme, dynamic colors, network families, LAN bypass, local controller settings, global transformations, notification controls, automatic startup and backup. Backup restore confirms replacement and whether to restore application settings. The runtime confirmation has a separate error state from archive validation.

## Accessibility and localization

Buttons and icons need localized action labels. Errors need readable text, independent of color. Secure fields hide account secrets. Long forms scroll, and tab selection follows official Material interaction and motion. A QR code uses an image with a text description. Test large font sizes, TalkBack focus order, resizing and restored selection with both compact and expanded panes.

The base resource set is Simplified Chinese. English uses the matching [localized strings](../../app/src/main/res/values-en/strings.xml). Android 13 and above use the [per-app language menu](https://developer.android.com/guide/topics/resources/app-languages) with the supported locales in [locale_config.xml](../../app/src/main/res/xml/locale_config.xml). Android 12 follows the system locale. Localized resources preserve format arguments. Technical messages from validators and native cores can retain their original language, field names and error codes. Protocol names, stored profile names, URI schemes and core API identifiers remain stable.
