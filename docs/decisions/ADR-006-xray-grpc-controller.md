# ADR-006 Xray gRPC controller

## Status

Accepted

## Decision

Use Xray’s gRPC services over an app-private Unix domain socket. The [Go command](../../native/xray/controller.go) uses upstream protobuf clients to read [handler tags](https://github.com/XTLS/Xray-core/blob/v26.12.22/app/proxyman/command/command.proto), [traffic and system stats](https://github.com/XTLS/Xray-core/blob/v26.12.22/app/stats/command/command.proto), [routing and balancers](https://github.com/XTLS/Xray-core/blob/v26.12.22/app/router/command/command.proto) and [observations](https://github.com/XTLS/Xray-core/blob/v26.12.22/app/observatory/command/command.proto). The Android adapter invokes `api bo` for a manual override and `api restartlogger` for log rotation. A command must finish within its deadline.

The dashboard returns tags and measurements. It omits full outbound settings. Android resolves UUID tags through the running session’s name map. Configuration validation uses `run -test` and version discovery uses `version`.

## Rationale and alternatives

Log lines do not provide an authoritative list of handlers or selected targets. A loopback TCP listener without authentication would expose local control to unrelated applications. The Unix socket lives under the application cache directory and is unique to the generated configuration. Host integration tests can supply a loopback address explicitly.

The interface exposes aggregate counters for Xray. The Clash API connection list and individual connection close operations have no equivalent in this adapter.
