# Core generators

[CoreConfigGenerator](../../app/src/main/java/com/tikara/moonveil/core/generator/CoreConfigGenerator.kt) defines a synchronous validation method, a suspending generation method, the target type and capability descriptions. [TargetGenerator](../../app/src/main/java/com/tikara/moonveil/core/generator/TargetGenerator.kt) implements common checks. The generator receives a validated document and `GenerationContext` containing a directory, controller settings, TUN flag, effective policy, Xray socket address, resource files, initial selections, Mihomo overrides and a flag indicating live generation.

The generator returns `GeneratedCoreConfig` with the main file, listed files, target, document revision and validation result. The [pipeline](config-pipeline.md) owns side files, native validation, publication and export. A capability description expresses a policy for the pinned versions in [the core lock](../../gradle/core-versions.properties). It does not establish successful handshakes with arbitrary servers.

## Mapping matrix

This table covers generation from the unified graph. A native profile keeps its own schema during patching and scripting. The pipeline applies platform settings and invokes the selected core’s validator. Creating an [editable graph copy](unified-config.md) requires every retained field to have a supported translation.

An ordinary cell describes a supported translation. **Partial** requires an explicit acknowledgement in the document. **Unsupported** blocks generation. The same rule applies to nested conditions and referenced objects.

| Feature | Mihomo | Xray | sing-box |
| --- | --- | --- | --- |
| Direct and block | `DIRECT`, `REJECT` | `freedom`, unconditional firewall block | direct outbound, reject action |
| Node outbound | `proxies` | outbound handler | outbound or WireGuard endpoint |
| Manual group | select | **Partial** balancer override for new connections | selector |
| Latency group | url-test | **Partial** leastPing with shared Observatory probe | urltest |
| Ordered failover | fallback | **Unsupported** | **Unsupported** |
| Load balance | load-balance | **Partial** roundRobin | **Unsupported** |
| Group inside group | Supported with cycle checks | **Unsupported** for nested balancers | Supported with cycle checks |
| Chain or relay | dialer-proxy | streamSettings.sockopt.dialerProxy | detour |
| Inbound account matching | IN-USER | **Unsupported** for local accounts without a routing email | auth_user |
| VPN application selection | Android allow or deny list | Android allow or deny list | Android allow or deny list |
| Package condition | `PROCESS-NAME` in Android TUN | **Unsupported** | `package_name` in Android TUN |
| Executable path condition | **Unsupported** | **Unsupported** | **Unsupported** |
| Route to a DNS outbound | **Unsupported** | `dns` handler | `hijack-dns` |
| Rule provider | rule-providers | **Unsupported** | route.rule_set |
| Proxy provider | proxy-providers | **Unsupported** | **Unsupported** |
| Geo domains and IP ranges | GEOSITE, GEOIP | geosite, geoip | Use native rule sets |
| DNS server outbound binding | Address fragment | **Unsupported** | detour |
| Fake-IP and DNS fallback | Both | **Unsupported** | Fake-IP only |
| TUN | JNI listener | Process descriptor | libbox platform callback |
| Native validation | `-t -d … -f …` | `run -test -config …` | `Libbox.checkConfig` |

DNS rules choose a server by exact domain or suffix. All three generators reject a traffic rule with `RouteAction.Dns`. The DNS outbound row refers to `RouteAction.Outbound` targeting `OutboundDefinition.Dns`. Chains and relay groups expand into ordered hops. Each member must resolve to a proxy or a chain.

## Endpoint fields

The common endpoint inventory comprises HTTP, SOCKS, Shadowsocks, VMess, VLESS, Trojan, Hysteria2, AnyTLS and WireGuard. AnyTLS has no Xray mapping. VMess and VLESS require UUID credentials. Shadowsocks requires a cipher. Hysteria2 and AnyTLS require TLS. A VLESS flow belongs only to VLESS. Transport choices include TCP, WebSocket and gRPC for VMess, VLESS and Trojan. HTTPUpgrade is available in the Xray and sing-box generators.

REALITY needs a VLESS endpoint, TLS, a server name, a public key and certificate verification. The generators reject TLS on Shadowsocks and WireGuard. sing-box also rejects TLS on SOCKS. Mihomo rejects ECH for HTTP and SOCKS. ECH and REALITY cannot be enabled together. Xray rejects insecure certificate verification. WireGuard requires interface prefixes, a private key, one peer with public key, endpoint and allowed prefixes. The format supports an optional preshared key, MTU, keepalive interval and three reserved bytes. Mihomo accepts one address per IP family here.

## [Mihomo](../../app/src/main/java/com/tikara/moonveil/core/generator/MihomoConfigGenerator.kt)

The generator writes a JSON object compatible with YAML into `config.yaml`. It uses named listeners and resolves account IDs to username/password entries. Rules use the ordered Mihomo string syntax. Local providers use relative paths. Remote providers carry URL, interval and configured headers. Both graph and native profiles pass through `prepareMihomo`. Android owns TUN. The app supplies a loopback HTTP controller by default. Explicit overrides can change the bind address and add a separate TLS listener. See [Mihomo on Android](../MIHOMO_CORE.md).

## [Xray](../../app/src/main/java/com/tikara/moonveil/core/generator/XrayConfigGenerator.kt)

An immediate block uses one [Freedom firewall rule](https://github.com/XTLS/Xray-core/blob/v26.12.22/infra/conf/freedom.go) with action `block`, delay zero and log level `none`. The [runtime](https://github.com/XTLS/Xray-core/blob/v26.12.22/proxy/freedom/freedom.go) otherwise delays closing by 30–90 seconds. A conditional firewall cannot be normalized as a universal block or a direct outbound.

Use UUID tags because Xray selects candidate handlers by prefix. A conjunction becomes one field map. A disjunction expands into alternative rules with a stable suffix per alternative. Duplicate constraints on the same native field can accidentally widen a match. Reject combinations that cannot be encoded exactly. Limit the Cartesian expansion of a conjunction to 4096 alternatives.

For incoming proxy accounts, the native [SOCKS settings](https://github.com/XTLS/Xray-core/blob/v26.12.22/infra/conf/socks.go) and [HTTP settings](https://github.com/XTLS/Xray-core/blob/v26.12.22/infra/conf/http.go) give `accounts` precedence over `users`. Password authentication must be enabled on mixed and SOCKS listeners to make the configured accounts effective. Conversion rejects an ambiguous account list with authentication disabled.

The application injects stats, policy flags and an API socket. A TUN session has a leading DNS rule scoped to the TUN tag and destination port 53. With DNS interception disabled the leading rule additionally matches only the virtual DNS addresses. A generated manual balancer starts with the saved member when valid or the first candidate otherwise. The session retains the full list for future overrides. A latency group registers its candidates with Observatory. All latency groups must share one probe URL. [The balancer implementation](https://github.com/XTLS/Xray-core/blob/v26.12.22/app/router/balancing.go) distinguishes the active override from strategy-selected candidates.

## [sing-box](../../app/src/main/java/com/tikara/moonveil/core/generator/SingBoxConfigGenerator.kt)

Logical expressions map to nested `route.rules`. Unconditional routed traffic uses `route.final`. Block and DNS actions use `reject` and `hijack-dns`. The generator creates a direct mode and creates global mode when proxy targets exist. A `GLOBAL` selector is added for eligible proxy targets unless that tag already exists. A raw profile can instead define its own modes. [The mode manager](https://github.com/SagerNet/sing-box/blob/v1.14.11/experimental/clashmode/mode_list.go) derives available modes from routing and DNS rules.

DNS servers use typed transports. A named DNS endpoint needs a domain resolver. Remote rule sets carry an update interval only when positive. Rule sets with custom headers require a local download. Locally managed rules use the verified file. [libbox validation](https://github.com/SagerNet/sing-box/blob/v1.14.11/experimental/libbox/config.go) constructs and closes a temporary instance with a platform stub. Android device tests must exercise the actual platform callbacks.

## Extensions and upgrades

Document extensions are separate from app-level Mihomo overrides. Global extensions accept Mihomo log level, sniffer and GeoIP data mode, Xray log level and domain strategy, and sing-box log level. An explicit Mihomo data mode must agree with the [bound GeoIP file](resource-management.md). Per-node flags include Mihomo UDP and the two other cores’ TCP Fast Open settings. The generator checks the option namespace, boolean values and Xray domain strategy. The native validator checks log levels. For a core upgrade, verify source tags and binding version, inspect option changes, update the matrix, then run the [compatibility suite](testing-strategy.md).
