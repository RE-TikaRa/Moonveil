# Core generators

[CoreConfigGenerator](../../app/src/main/java/com/tikara/moonveil/core/generator/CoreConfigGenerator.kt) defines a synchronous validation method, a suspending generation method, the target type and capability descriptions. [TargetGenerator](../../app/src/main/java/com/tikara/moonveil/core/generator/TargetGenerator.kt) implements common checks. The generator receives a validated document and `GenerationContext` containing a directory, controller settings, TUN flag, effective policy, Xray socket address, resource files and initial selections.

The generator returns `GeneratedCoreConfig` with the main file, listed files, target, document revision and validation result. The [pipeline](config-pipeline.md) owns side files, native validation, publication and export. A capability description expresses a policy for the pinned versions in [the core lock](../../gradle/core-versions.properties). It does not establish successful handshakes with arbitrary servers.

## Mapping matrix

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
| Application matching | Android package policy | Android package policy | Package policy and package_name in Android TUN |
| Rule provider | rule-providers | **Unsupported** | route.rule_set |
| Proxy provider | proxy-providers | **Unsupported** | **Unsupported** |
| Geo domains and IP ranges | GEOSITE, GEOIP | geosite, geoip | Use native rule sets |
| DNS server outbound binding | Address fragment | **Unsupported** | detour |
| Fake-IP and DNS fallback | Both | **Unsupported** | Fake-IP only |
| TUN | JNI listener | Process descriptor | libbox platform callback |
| Native validation | `-t -d … -f …` | `run -test -config …` | `Libbox.checkConfig` |

## Endpoint fields

The common endpoint inventory comprises HTTP, SOCKS, Shadowsocks, VMess, VLESS, Trojan, Hysteria2, AnyTLS and WireGuard. AnyTLS has no Xray mapping. VMess and VLESS require UUID credentials. Shadowsocks requires a cipher. Hysteria2 and AnyTLS require TLS. A VLESS flow belongs only to VLESS. Transport choices include TCP, WebSocket and gRPC for VMess, VLESS and Trojan. HTTPUpgrade is available in the Xray and sing-box generators.

REALITY needs a VLESS endpoint, TLS, a server name and a public key. ECH and REALITY cannot be enabled together. Xray rejects insecure certificate verification. WireGuard requires interface prefixes, a private key, one peer with public key, endpoint and allowed prefixes. The format supports an optional preshared key, MTU, keepalive interval and three reserved bytes. Mihomo accepts one address per IP family here.

## [Mihomo](../../app/src/main/java/com/tikara/moonveil/core/generator/MihomoConfigGenerator.kt)

The generator writes a JSON object compatible with YAML into `config.yaml`. It uses named listeners and resolves account IDs to username/password entries. Rules use the ordered Mihomo string syntax. Local providers use relative paths. Remote providers carry URL, interval and configured headers. The application injects the loopback controller and removes the native TUN section because the service owns its descriptor. See [Mihomo on Android](../MIHOMO_CORE.md).

## [Xray](../../app/src/main/java/com/tikara/moonveil/core/generator/XrayConfigGenerator.kt)

An immediate block uses one [Freedom firewall rule](https://github.com/XTLS/Xray-core/blob/v26.12.22/infra/conf/freedom.go) with action `block`, delay zero and log level `none`. The [runtime](https://github.com/XTLS/Xray-core/blob/v26.12.22/proxy/freedom/freedom.go) otherwise delays closing by 30–90 seconds. A conditional firewall cannot be normalized as a universal block or a direct outbound.

Use UUID tags because Xray selects candidate handlers by prefix. A conjunction becomes one field map. A disjunction expands into alternative rules with a stable suffix per alternative. Duplicate constraints on the same native field can accidentally widen a match. Reject combinations that cannot be encoded exactly. Limit the Cartesian expansion of a conjunction to 4096 alternatives.

For incoming proxy accounts, the native [SOCKS settings](https://github.com/XTLS/Xray-core/blob/v26.12.22/infra/conf/socks.go) and [HTTP settings](https://github.com/XTLS/Xray-core/blob/v26.12.22/infra/conf/http.go) give `accounts` precedence over `users`. Password authentication must be enabled on mixed and SOCKS listeners to make the configured accounts effective. Conversion rejects an ambiguous account list with authentication disabled.

The application injects stats, policy flags and an API socket. A TUN session has a leading DNS rule scoped to the TUN tag and destination port 53. A latency group registers its candidates with Observatory. All latency groups must share one probe URL. [The balancer implementation](https://github.com/XTLS/Xray-core/blob/v26.12.22/app/router/balancing.go) distinguishes the active override from strategy-selected candidates.

## [sing-box](../../app/src/main/java/com/tikara/moonveil/core/generator/SingBoxConfigGenerator.kt)

Logical expressions map to nested `route.rules`. Unconditional routed traffic uses `route.final`. Block and DNS actions use `reject` and `hijack-dns`. The generator creates a direct mode and creates global mode when proxy targets exist. The `GLOBAL` selector supplies the global destination. A raw profile can instead define its own modes. [The mode manager](https://github.com/SagerNet/sing-box/blob/v1.14.11/experimental/clashmode/mode_list.go) derives available modes from routing and DNS rules.

DNS servers use typed transports. A named DNS endpoint needs a domain resolver. Remote rule sets carry an update interval. Locally managed rules use the verified file. [libbox validation](https://github.com/SagerNet/sing-box/blob/v1.14.11/experimental/libbox/config.go) constructs and closes a temporary instance with a platform stub. Android device tests must exercise the actual platform callbacks.

## Extensions and upgrades

Global extensions accept Mihomo log level, sniffer and GeoIP data mode, Xray log level and domain strategy, and sing-box log level. An explicit Mihomo data mode must agree with the [bound GeoIP file](resource-management.md). Per-node flags include Mihomo UDP and the two other cores’ TCP Fast Open settings. The target checks the option namespace and value. For a core upgrade, verify source tags and binding version, inspect option changes, update the matrix, then run the [compatibility suite](testing-strategy.md).
