# ADR-002 Core capability validation

## Status

Accepted

## Decision

Validate references and graph invariants first. The target generator then classifies native mappings as `Full`, `Partial` or `Unsupported`. A partial mapping needs a reason, an acknowledgement in the document and a behavioral test. Unsupported settings prevent generation. The document can still be saved for editing or another target.

The [target validator](../../app/src/main/java/com/tikara/moonveil/core/generator/TargetGenerator.kt) classifies group mappings. Xray manual selectors, latency groups and load balancing require acknowledgement. Incompatible listeners, routing conditions, DNS options and resource formats produce field-specific errors. Native profiles go through their own core validator. Conversion to the shared graph has additional field checks.

Use the path and core to identify the offending field. Store the accepted capability keys in `acknowledgedCapabilities`. The target picker clears them when the core changes. Reassess the keys and fixtures when a core changes semantics.

## Rationale

An [Xray balancer](https://github.com/XTLS/Xray-core/blob/v26.12.22/app/router/balancing.go) accepts an override for new connections. A [sing-box selector](https://github.com/SagerNet/sing-box/blob/v1.14.11/experimental/clashapi/proxies.go) exposes an ordered list and an explicit selection. Selecting a group member through a common UI requires different startup behavior and different API calls.

## Alternatives

A syntax-only check cannot distinguish a working selector from a randomly chosen exit. Falling back to direct traffic can expose destinations that the profile intended to block. The [mapping table](../design/core-generators.md) describes the permitted mappings.
