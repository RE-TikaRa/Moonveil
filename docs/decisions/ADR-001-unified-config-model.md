# ADR-001 Unified configuration model

## Status

Accepted

## Decision

A `ConfigDocument` owns typed nodes, users, inbounds, outbounds, route rules and DNS settings. Relationships use UUIDs. A proxy outbound references a node. A group or chain references outbounds. Direct, block and DNS targets have explicit semantics. Names can change without rewriting relationships.

A native profile references its main snapshot and any attached file snapshots in the same revision. A subscription also records its source. [Conversion](../design/config-pipeline.md) creates a separate editable graph and requires a profile without attached files. A parser must report a setting it cannot represent when normalization would change routing. The original remains available even if conversion fails.

## Rationale

[Overcast’s configuration](https://github.com/zetaloop/Overcast/blob/c904fdef9f560c8f34521f51b0cbfdf64d4f67fe/src/config.rs) and [rule tree](https://github.com/zetaloop/Overcast/blob/c904fdef9f560c8f34521f51b0cbfdf64d4f67fe/src/route.rs) associate users, listeners and destinations by identity. Moonveil applies this model to one active core session. Android package inclusion belongs to `PlatformNetworkPolicy`. An authenticated inbound account identifies a client within the core.

## Alternatives

Using Mihomo YAML as the shared model would tie Xray balancers and sing-box endpoints to Mihomo group semantics. Storing only three native files would require separate dependency editors and make cross-core validation difficult.

See [the configuration model](../design/unified-config.md) and [routing](../design/orchestration.md).
