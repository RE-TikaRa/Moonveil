# Script system

Moonveil scripts are synchronous JavaScript function bodies. [QuickJsScriptEngine](../../app/src/main/java/com/tikara/moonveil/core/pipeline/QuickJsScriptEngine.kt) receives configuration JSON, a script definition and its execution context. Each enabled script receives a fresh copy of the previous result. An explicit object return replaces the configuration. Returning `undefined` keeps the mutated input object.

The [pipeline](config-pipeline.md) runs Global before Profile. Each stage applies enabled document merges in order, followed by enabled scripts. In Global, the app-wide merge precedes the document merges and the app-wide script precedes the document scripts. Converting a native document into a graph applies only the document’s own transformations.

## Contract

| Parameter | Meaning |
| --- | --- |
| `config` | A normalized document for graph profiles, or the parsed target object for a native profile. |
| `context.profileId`, `context.profileName` | Selected document identity and label. |
| `context.targetCore` | `Mihomo`, `Xray` or `SingBox`. |
| `context.variables` | Frozen string map, empty in the standard pipeline. |
| `context.resources` | Frozen map from the original document’s provider and Geo resource IDs to their names. |

For example, this document-level script changes the DNS behavior of a graph containing servers.

```js
if (config.schemaVersion && config.dns.servers.length && context.targetCore === "Mihomo") {
    config.dns.fakeIpEnabled = true
}
```

A script must return a non-null JSON object or finish without a return value. Arrays and asynchronous results are rejected. For a graph, the document ID, revision, schema, target, source, main snapshot, attached file map, transforms and capability acknowledgements must survive transformation. The pipeline checks nesting depth and object shape after each script. For graphs it also checks [document identity](unified-config.md) and references after each script. The core validates the final native result after platform settings are applied.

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

The JNI entry point creates a fresh runtime and context, disables blocking, installs an interrupt callback and evaluates the program. It returns UTF-8 JSON or an exception. The [JNI bridge](../../native/quickjs/script.c) limits exception text to 512 UTF-16 code units. The context and runtime are released for each call. No filesystem, process, network or Android objects are supplied. This is an in-process VM. The time limit is cooperative and the interrupt count does not represent a precise instruction count.

The runtime log records completed script timing and output size. A failure stops the [pipeline](config-pipeline.md) before publication. Scripts may read the input profile, so import and backup must treat their source and the configuration as sensitive. See [ADR-003](../decisions/ADR-003-quickjs-sandbox.md).
