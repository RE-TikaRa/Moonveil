# ADR-003 QuickJS configuration scripts

## Status

Accepted

## Decision

Run a synchronous JavaScript function in a fresh QuickJS-NG runtime for each enabled script. The function receives the configuration and a read-only context. The bridge supplies no host I/O functions. Enforce source, output, memory, stack, interrupt and time limits. Check the JSON object and nesting depth after every script. For a graph, validate identity, attached file references and graph invariants after each script. The selected core validates the final native configuration after all transformations and platform settings.

The [Kotlin wrapper](../../app/src/main/java/com/tikara/moonveil/core/pipeline/QuickJsScriptEngine.kt) defines the contract. The [JNI bridge](../../native/quickjs/script.c) uses the [QuickJS-NG runtime API](https://github.com/quickjs-ng/quickjs/blob/v0.19.0/quickjs.h). See [the script API](../design/script-system.md).

## Rationale and alternatives

WebView ties configuration generation to a browser lifecycle. Lua would require a different language contract. WASM modules would require a module format, a toolchain and an import ABI for small configuration edits. QuickJS accepts JavaScript source and runs without an Android activity. The VM runs in the application process, so scripts must come from a trusted configuration source.
