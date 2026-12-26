# Connections, rules, logs and diagnostics

## Data flow

```mermaid
flowchart LR
    Session[Running session] --> Clash[Clash API]
    Session --> GRPC[Xray gRPC]
    Clash --> Snapshot[Connection snapshot and counters]
    GRPC --> Stats[Handler tags and aggregate counters]
    Snapshot --> Screen[Connections screen]
    Stats --> Screen
    Screen --> Detail[Select a connection]
    Detail --> Editor[Review rule suggestions]
    Editor --> Check[Validate candidate, session and revision]
    Check --> Save[Save a revision or a separate graph]
    Save --> Service[Request reload or start]
    Service --> Status[Runtime status]
```

The [Clash client](../../app/src/main/java/com/tikara/moonveil/core/clash/MihomoControllerClient.kt) reads connection counters and rows from one response. A row contains its controller ID, host, destination IP and port, source, network, process fields, start time, observed chain, rule and byte totals when present. Keep host and address separate. An IPv6 literal must not be split on its final colon to recover metadata.

Use connection IDs only within the current session. Refresh requests cancel earlier refreshes. A page change or a new session invalidates stale results. Closing one or all connections goes through the active controller and triggers a refresh. Xray exposes aggregate traffic, uptime, memory and tags. The screen identifies the absence of a per-connection stream and omits connection controls.

## Rule creation

[RuntimeScreens](../../app/src/main/java/com/tikara/moonveil/ui/runtime/RuntimeScreens.kt) derives suggestions from fields that exist. A host may produce an exact match or suffix. A literal IPv4 or IPv6 address produces a host CIDR. Nonempty application and path metadata, transport and port can supply additional conditions. Package ownership is platform-dependent. A process string alone does not establish Android package identity. [sing-box](https://github.com/SagerNet/sing-box/blob/v1.14.11/experimental/clashapi/connections.go) reports a combined path and user string. On this Android adapter, the first package also supplies the user name. Only the matching package pair is offered as an application rule. A bare UID cannot supply a path. Mihomo's inbound account can generate a user rule only when it matches a single account in the document.

The user chooses a condition and target, then reviews the rule. The pipeline resolves resources, applies transformations and checks the candidate with the native validator. The app compares the captured session and revision with the current state. The selected rule is inserted at the front of the list, before any default. The target generator rejects unsupported package and process rules. A native profile is converted to a separate graph so a later subscription download cannot overwrite the new rule. A valid edit creates a revision. A profile update carries the originating session, destination ID and new revision. The service discards the update if another session has started, then validates the native artifact before activating it.

The rule page filters type, condition and target. [Mihomo](https://github.com/MetaCubeX/mihomo/blob/v1.19.36/hub/route/rules.go) provides `extra.hitCount` for wrapped rules, including a genuine zero. Omit the counter if the field is absent. The [sing-box rule response](https://github.com/SagerNet/sing-box/blob/v1.14.11/experimental/clashapi/rules.go) has type, payload and action. Xray has no hit count in its rule list.

The rule page resolves Xray rule and outbound tags through the running label map. A compound rule expanded into alternatives uses the original UUID with a numeric suffix. The observed chain and rule explain what the core reported. Rule counts, inferred paths and external Geo lookups must not be presented as observed hits.

## Logs

[RuntimeLog](../../app/src/main/java/com/tikara/moonveil/core/runtime/RuntimeStatus.kt) merges application events and core output. Android receives Mihomo streaming logs, libbox command messages and Xray process lines. It records time, normalized level and a redacted message. The in-memory limit is 500 entries. When the private journal exceeds 1 MiB the next write retains the most recent 200 entries. The view lists newest first and filters by level and free text. Export writes the filtered messages in chronological order. Clearing removes the journal and clears the in-memory list.

Redaction shortens messages, masks URL-like text, known secret fields and UUIDs. It cannot identify every free-form secret, IP or domain. Do not concatenate configuration bodies, identity material, arbitrary headers or complete API responses into application logs. Users should inspect exported text before sharing it.

## Diagnostics

[DiagnosticsRepository](../../app/src/main/java/com/tikara/moonveil/core/diagnostics/DiagnosticsRepository.kt) combines the app version, Android API, pinned core versions, runtime version and error, active revision, network preferences, validation counts, unreadable-document count, resource status and recent redacted logs. Use a document index and shortened resource digest instead of publishing profile URLs and headers. An explicit file-picker operation exports the JSON.

## Failure classification

A diagnostic report for a failed native check must distinguish schema validation, target capabilities, native validation, VPN permission and runtime startup. Preserve the stage and exact failing field when available. A report for migration or restore should include counts and failure categories without original contents. When an operation exposes no structured code, show the redacted native error. Never synthesize a successful check from the presence of an APK or a saved revision.
