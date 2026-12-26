# Script system

Moonveil scripts are synchronous JavaScript function bodies. [QuickJsScriptEngine](../../app/src/main/java/com/tikara/moonveil/core/pipeline/QuickJsScriptEngine.kt) receives configuration JSON, a script definition and its execution context. Each enabled script receives a fresh copy of the previous result. An explicit object return replaces the configuration. Returning `undefined` keeps the mutated input object.

## Contract

| Parameter | Meaning |
| --- | --- |
| `config` | A normalized document for graph profiles, or the parsed target object for a native profile. |
| `context.profileId`, `context.profileName` | Selected document identity and label. |
| `context.targetCore` | `Mihomo`, `Xray` or `SingBox`. |
| `context.variables` | Read-only string map. |
| `context.resources` | Read-only map of resource UUIDs to display names. |

For example, this document-level script changes the DNS behavior of a graph containing servers.

```js
if (config.schemaVersion && config.dns.servers.length && context.targetCore === "Mihomo") {
    config.dns.fakeIpEnabled = true
}
```

A script must return a non-null JSON object or finish without a return value. Arrays and asynchronous results are rejected. For a graph, the document ID, revision, schema, target, source, native snapshot, transforms and capability acknowledgements must survive transformation. Graph validation runs after script execution. A native profile goes through the target's original schema and native check.

## Execution limits

| Limit | Enforcement |
| --- | --- |
| Source | 256 KiB in UTF-8 |
| Output | 2 MiB in UTF-8 |
| VM memory | 32 MiB |
| VM stack | 256 KiB |
| Time | 2 seconds checked by the interrupt handler |
| Interrupt budget | 10,000 handler calls |
| JSON depth | 96 nested arrays or objects |

The JNI entry point creates a fresh runtime and context, disables blocking, installs an interrupt callback and evaluates the program. It returns UTF-8 JSON or an exception. The context and runtime are released for each call. No filesystem, process, network or Android objects are supplied. This is an in-process VM. The time limit is cooperative and the interrupt count does not represent a precise instruction count.

The runtime log records completed script timing and output size. A failure stops the [pipeline](config-pipeline.md) before publication. Scripts may read the input profile, so import and backup must treat their source and the configuration as sensitive. See [ADR-003](../decisions/ADR-003-quickjs-sandbox.md).
