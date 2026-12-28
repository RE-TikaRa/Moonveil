# Proxy orchestration

[Overcast’s graph](https://github.com/zetaloop/Overcast/blob/c904fdef9f560c8f34521f51b0cbfdf64d4f67fe/src/graph.rs) evaluates rule coverage in the context of a listener and an account. Moonveil keeps the same relationship between a listener, an authenticated identity and a destination. Its Android service runs one selected core per session.

## Graph compilation

1. Resolve accounts, listeners, nodes, outbounds, providers and DNS servers by UUID. Report duplicate or dangling references at their original field paths.
2. Resolve groups and chains from their leaves. If no remaining object can be resolved, report the names of the unresolved cycle and its dependents.
3. Materialize HTTP, SOCKS and mixed listeners. For local mode the graph defaults to a mixed listener on port 7890 when no proxy listener exists. Mihomo respects explicit port overrides, including disabled ports. TUN mode can run without a local proxy port.
4. Convert nonparticipating listeners into leading direct rules. Flatten child scopes and append a direct default if the document lacks an unconditional terminal rule.
5. Expand proxy chains and resolve tags for the selected core. Run the [target checks](core-generators.md) before writing a configuration.

The implementation is in [CompiledGraph](../../app/src/main/java/com/tikara/moonveil/core/generator/CompiledGraph.kt). Its output includes listener and account maps, endpoint hops, groups, routes, DNS bindings, resources and extensions. Native imports preserve the source separately.

## Ordered rule semantics

A rule consists of a predicate, an action and zero or more children. Evaluate children within the parent predicate in list order. The parent action covers the remainder. A final unconditional child covers the entire remainder, so the compiler omits the parent's own action. Default rules must be last among their siblings.

For a parent matching `example.org` and its subdomains, a child matching TCP port 443, and an unrelated default, the compiler evaluates these destinations in order.

| Effective predicate | Destination |
| --- | --- |
| Suffix `example.org` AND TCP AND port 443 | Chain A |
| Suffix `example.org` | Group B |
| Always | Direct |

`All` and `Any` permit nested expression trees. Domain, suffix, keyword, regular expression, CIDR, port range, network, protocol, GeoIP, GeoSite, package, process path, inbound, account and rule-set conditions have distinct encodings. A field must have a supported mapping on the selected target. For Xray a disjunction expands into alternative rules. Each conjunction rejects conflicting constraints on the same native field and caps its Cartesian expansion at 4,096 alternatives. The editor preserves rule IDs when reordering and presents names for UUID references.

## Chains and groups

A proxy references one node. An ordered chain [A, B, C] dials A first, reaches B through A, then C through B. The final tag is the chain's public tag. Private intermediate tags use the chain UUID and hop index. Reusing a proxy in two chains leaves its standalone definition unchanged. A relay group uses the same expansion. A chain can include a proxy or an acyclic subchain.

Manual groups can point to direct traffic, proxies, chains or other supported groups. The target validator rejects incompatible members. A provider supplies an additional membership source for Mihomo. Runtime choices are stored per document, using stable IDs where available. An absent member cannot be restored. An Xray standalone export carries all candidates for the manual group’s random balancer. During an Android session it starts with the saved member or the first valid candidate, and the controller retains the complete selection list.

## DNS and Android policy

DNS rules bind exact domains or suffixes to server IDs. A DNS server may refer to an allowed outbound. A DNS outbound cannot resolve its own server. Shared DNS settings can replace native DNS before Mihomo applies its field overrides. A native Mihomo profile without enabled DNS defaults to the built-in Fake-IP policy. See [precedence](config-pipeline.md). DNS hijacking, fake addresses and upstream nameserver selection are separate decisions.

`PlatformNetworkPolicy` applies before traffic reaches the core. The application policy selects the VPN package set. Only admitted traffic reaches package rules. With a resolvable owner in Android VPN mode, Mihomo emits `PROCESS-NAME` and sing-box emits `package_name`. Xray rejects package conditions. All three graph generators reject executable-path conditions on Android.

## Diagnostics

Use the generated order, display names and the controller’s observed rule or chain to explain a live decision. The controller may expose only a tag, a type or aggregate statistics. A missing rule hit is unknown. Any offline explanation involving unresolved DNS, provider contents, Geo data or package ownership must identify that missing input. Never infer a hit from suffix similarity alone.
