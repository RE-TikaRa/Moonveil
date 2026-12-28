# Unified configuration model

The [Kotlin model](../../app/src/main/java/com/tikara/moonveil/core/config/ConfigModel.kt) defines the portable document. [ConfigCodec](../../app/src/main/java/com/tikara/moonveil/core/config/ConfigCodec.kt) defines its JSON names and [ConfigMigration](../../app/src/main/java/com/tikara/moonveil/core/config/ConfigMigration.kt) upgrades earlier schemas. Room stores a head and immutable revisions. Each committed save creates a new revision. Runtime state belongs to a separate `CoreSession`.

## Document boundaries

| Field | Contract |
| --- | --- |
| `id`, `schemaVersion`, `revision` | Stable document UUID, schema level and optimistic concurrency token. A new document starts with revision zero in memory. |
| `name`, `targetCore` | Display name and one of `Mihomo`, `Xray`, `SingBox`. |
| `source` | Optional location, target core, refresh interval, server interval preference, User-Agent, proxy preference, last update, age identity URI, traffic counters, quota and expiry. |
| `nativeSnapshotId` | Optional immutable file reference. The snapshot must belong to this document and target. |
| `files` | Relative attachment paths mapped to immutable snapshot IDs for the same document and target. Directory operations update the affected paths in one revision. |
| `users`, `inbounds` | Shared accounts and listeners. A listener contains account UUIDs and a rule participation flag. |
| `nodes` | Endpoint protocol, address, port, credentials, cipher, flow, transport, TLS, WireGuard peer and extensions. |
| `outbounds` | Named destinations identified by UUID. A proxy uses a node ID. Chains and groups use ordered outbound IDs. |
| `routeRules` | Ordered trees of condition, action and children. |
| `dns` | Servers with optional outbound IDs, DNS rules, hosts, fake-IP settings and fallback addresses. |
| `providers`, `geoResources` | Resource IDs and source descriptors used by the generator. A proxy group can reference proxy providers. A rule-set condition references a rule provider. |
| `platformPolicy` | Package allow or deny set, LAN bypass, IP families, TUN stack, DNS interception, VPN bypass and system HTTP proxy. The [pipeline](config-pipeline.md) computes the effective session policy. |
| `merges`, `scripts` | Ordered transformations with stage and enabled flag. |
| `extensions`, `acknowledgedCapabilities` | Namespaced target options and explicit permissions for partial mappings. |

The three document shapes share this schema. A local graph has neither a source nor a snapshot. A native file has a snapshot and may have a subscription. A subscription without its first snapshot can be updated but cannot start. A standalone graph import receives a new document ID and keeps all internal relationships. A backup restore preserves document IDs and revisions.

```mermaid
erDiagram
    CONFIG_DOCUMENT ||--|{ CONFIG_REVISION : retains
    CONFIG_DOCUMENT ||--o{ RAW_SNAPSHOT : preserves
    CONFIG_REVISION }o--o{ RAW_SNAPSHOT : refers_to
    CONFIG_DOCUMENT ||--o{ USER_ACCOUNT : defines
    CONFIG_DOCUMENT ||--o{ INBOUND : defines
    INBOUND }o--o{ USER_ACCOUNT : accepts
    CONFIG_DOCUMENT ||--o{ OUTBOUND : defines
    OUTBOUND }o--o| NODE : uses
    OUTBOUND }o--o{ OUTBOUND : contains
    ROUTE_RULE }o--o| OUTBOUND : selects
    ROUTE_RULE }o--o{ ROUTE_RULE : scopes
    DNS_RULE }o--|| DNS_SERVER : selects
    DNS_SERVER }o--o| OUTBOUND : dials_through
    CONFIG_DOCUMENT }o--o{ MANAGED_RESOURCE : binds
```

## Storage and validation

Graph entities use UUIDs for cross-references. Conditions and actions are embedded. Xray uses outbound UUIDs as tags. Mihomo and sing-box generally use display names with reserved tags for built-in policies. A rename preserves graph references. Editing a proxy target retains the outbound ID. A deletion must account for every referencing rule, nested condition, chain, group, account, DNS server and provider. The editor shows these dependencies and the validator checks them independently.

[ConfigValidator](../../app/src/main/java/com/tikara/moonveil/core/config/ConfigValidation.kt) checks UUID format and uniqueness, missing references, ports, CIDRs, mutually exclusive package policies, required credentials and group cycles. It reports indexed field paths. [TargetGenerator](../../app/src/main/java/com/tikara/moonveil/core/generator/TargetGenerator.kt) adds core-specific issues and acknowledgement keys. A valid graph can be stored even if its selected target cannot generate it.

## Native conversion

`RawConfigImporter` decodes YAML with a safe constructor for Mihomo and reads JSON for all three targets. Plain or Base64-encoded node link lists are accepted for Mihomo. The importer builds a manual selector and a catch-all rule and rejects incomplete conversions. Graph conversion registers native tags before resolving forward references. Detours become chain members, listeners reference shared accounts, and DNS and rules resolve names to the newly assigned IDs. A native file stays intact. Conversion writes a separate graph with its own revision history.

[NativeOptions](../../app/src/main/java/com/tikara/moonveil/core/config/NativeOptions.kt) checks the supported field set before conversion. An unrecognized option in a checked object stops normalization with its field path. This includes custom TLS verification and transport headers, arbitrary proxy group options, custom balancer fallback and logical rule inversion. A multi-peer WireGuard endpoint or local provider without a portable source requires the original file. The original remains available regardless of conversion outcome.

Conversion requires a profile without attached files. Enabled document merges and scripts run on the native schema when making a graph copy. The saved copy contains the transformed values, network policy and Geo references. Application-wide transformations run in the graph pipeline when activated. They can use the schema indicator to distinguish graph and native objects. See the [mapping matrix](core-generators.md) for the target semantics. Native controllers and platform TUN options remain application-owned. A graph export serializes the document, a native export regenerates its target, and a snapshot export returns the saved bytes.

## Extension policy

The allowed namespaces are `extensions.mihomo`, `extensions.xray` and `extensions.singBox`. An option is read only by its owning target. Additions must specify the native field, validation rule, translation, import behavior and a round-trip test. Unknown top-level document keys are rejected. Schema changes require a migration and a backup round trip. See [persistence](data-migration.md) and [ADR-001](../decisions/ADR-001-unified-config-model.md).
