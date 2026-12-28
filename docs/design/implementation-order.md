# Integration order and acceptance criteria

Each generator integrates with the same document, revision store, Android policy and session protocol. A supported feature requires an observable test from import to traffic. Unsupported behavior must identify the target and the field that prevented generation.

```mermaid
flowchart TD
    Model[Graph, snapshots and revisions] --> Pipeline[Transforms and resources]
    Pipeline --> Mihomo[Mihomo and JNI]
    Pipeline --> Xray[Xray and gRPC]
    Pipeline --> Box[sing-box and libbox]
    Mihomo --> Service[Session control and recovery]
    Xray --> Service
    Box --> Service
    Service --> UI[Adaptive UI and diagnostics]
    Model --> Restore[Backup and restore]
    Restore --> Service
```

| Integration | Dependencies and acceptance |
| --- | --- |
| [Document store](unified-config.md) | Create and revise a graph without a running core. Check that migration and restore preserve document identities and snapshot bytes. A duplicate has a new document ID and independent snapshots. Check main-file export separately from a full backup. |
| [Mihomo](../MIHOMO_CORE.md) | Import YAML, normalize supported settings, edit, compile, run the native check, start through JNI and observe controller state. Verify direct, proxy, group, rule, DNS and provider decisions. |
| [Xray](../decisions/ADR-006-xray-grpc-controller.md) | Reuse graph fixtures. Validate alternative rules, balancer prefixes, process startup, descriptor transfer, statistics, logger, routing and Observatory. Explicitly verify partial and rejected mappings. |
| [sing-box](../decisions/ADR-005-sing-box-libbox-runtime.md) | Validate the pinned AAR, generated JSON, package policy, owner lookup, socket protection, command lifecycle, TUN, selector changes, log stream and shutdown. |
| [Configuration pipeline](config-pipeline.md) | Verify global and profile ordering, script limits, source preservation, native transformation, referenced files, conditional downloads and failure before publication. |
| [Subscriptions and files](resource-management.md) | Change a source, reject invalid content, restore an attachment tree and verify an offline start using cached providers and bundled Geo data. Confirm that external edits leave the active session files intact. |
| [Runtime and data](runtime-control.md) | Verify both in-place reload and engine replacement, failed activation, recovery, per-app grants, connection rules, logs spanning reconnects and startup diagnostics. |
| [Backup and recovery](data-migration.md) | Exercise local and WebDAV history, interrupted restore, settings selection and independent service confirmation. |
| [Adaptive UI](ui-information-architecture.md) | Verify all entry points and editors with the [device matrix](testing-strategy.md). Preserve selection, accessibility and explicit permission decisions. |

A change to a shared field requires a codec and migration decision, reference checks, updated mappings for all three targets, a UI representation and backup coverage. A target-only option belongs in its own namespace. A new platform capability needs a documented owner and a test on the platform that supplies it.
