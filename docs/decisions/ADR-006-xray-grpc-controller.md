# ADR-006 Xray gRPC controller

## Status

Accepted

## Decision

Use Xray’s gRPC services over an app-private Unix domain socket. The [Go command](../../native/xray/controller.go) uses upstream protobuf clients to read [handler tags](https://github.com/XTLS/Xray-core/blob/v26.12.22/app/proxyman/command/command.proto), [traffic and system stats](https://github.com/XTLS/Xray-core/blob/v26.12.22/app/stats/command/command.proto), [routing and balancers](https://github.com/XTLS/Xray-core/blob/v26.12.22/app/router/command/command.proto) and [observations](https://github.com/XTLS/Xray-core/blob/v26.12.22/app/observatory/command/command.proto). The Android adapter invokes `api bo` for a manual override and `api restartlogger` for log rotation. A command must finish within its deadline.

`moonveil-status` shares a five-second deadline across its gRPC calls. It reports inbound traffic counters, allocated memory, uptime, handler tags, rules and balancer selections. It queries observations for profiles declaring `observatory` or `burstObservatory`. An explicit override takes precedence over a single strategy-selected target. Generated sessions resolve UUID tags through the session label map. Native profiles keep their own tags.

[Android](../../app/src/main/java/com/tikara/moonveil/core/xray/XrayController.kt) allows eight seconds for status, version and control commands. The two control commands set a five-second API timeout. [Native validation](../../app/src/main/java/com/tikara/moonveil/core/pipeline/NativeConfigValidator.kt) allows twenty seconds for `run -test -config`.

## Rationale and alternatives

Log lines do not provide an authoritative list of handlers or selected targets. A loopback TCP listener without authentication would expose local control to unrelated applications. The Unix socket lives under the application cache directory and is unique to the generated configuration. Host integration tests can supply a loopback address explicitly.

VPN startup uses a separate, short-lived abstract Unix socket. Android checks the peer UID before sending the descriptor. The [child bootstrap](../../native/xray/tun_android.go) receives it using `SCM_RIGHTS` and sets `XRAY_TUN_FD` before Xray starts.

The interface exposes aggregate counters for Xray. The Clash API connection list and individual connection close operations have no equivalent in this adapter.
