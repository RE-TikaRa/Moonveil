package com.tikara.moonveil.core.pipeline

import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ScriptDefinition
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal object QuickJsRuntime {
    init {
        System.loadLibrary("moonveil_runtime")
    }

    external fun evaluate(program: ByteArray, timeoutMillis: Long, maxOutputBytes: Int): ByteArray
}

data class ScriptExecutionContext(
    val profileId: String,
    val profileName: String,
    val targetCore: String,
    val variables: Map<String, String> = emptyMap(),
    val resources: Map<String, String> = emptyMap(),
)

data class ScriptDiagnostics(
    val scriptId: String,
    val elapsedMillis: Long,
    val outputBytes: Int,
)

class QuickJsScriptEngine(
    private val timeoutMillis: Long = 2_000,
    private val maxSourceBytes: Int = 256 * 1024,
    private val maxOutputBytes: Int = 2 * 1024 * 1024,
) {
    suspend fun transform(
        configJson: String,
        script: ScriptDefinition,
        executionContext: ScriptExecutionContext,
    ): Pair<String, ScriptDiagnostics> = withContext(Dispatchers.Default) {
        val source = script.source
        require(source.encodeToByteArray().size <= maxSourceBytes) { "脚本超过 256 KiB" }
        val startedAt = System.nanoTime()
        val contextJson = JSONObject()
            .put("profileId", executionContext.profileId)
            .put("profileName", executionContext.profileName)
            .put("targetCore", executionContext.targetCore)
            .put("variables", JSONObject(executionContext.variables))
            .put("resources", JSONObject(executionContext.resources))
            .toString()
        val program = """
            (function() {
                "use strict";
                const config = JSON.parse(${JSONObject.quote(configJson)});
                const context = JSON.parse(${JSONObject.quote(contextJson)});
                Object.freeze(context.variables);
                Object.freeze(context.resources);
                Object.freeze(context);
                const transform = new Function("config", "context", '"use strict";\n' + ${JSONObject.quote(source)});
                const result = transform(config, context);
                const value = result === undefined ? config : result;
                if (!value || typeof value !== "object" || Array.isArray(value) || value.then) {
                    throw new TypeError("Expected a synchronous configuration object");
                }
                return JSON.stringify(value);
            })()
        """.trimIndent()
        val output = QuickJsRuntime.evaluate(program.encodeToByteArray(), timeoutMillis, maxOutputBytes)
        output.decodeToString() to ScriptDiagnostics(
            script.id, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt), output.size,
        )
    }
}

internal fun ConfigDocument.requireSameIdentity(output: ConfigDocument) {
    require(output.id == id && output.targetCore == targetCore &&
        output.revision == revision && output.schemaVersion == schemaVersion
    ) { "配置转换不能修改文档标识、版本或目标核心" }
    require(output.source == source && output.nativeSnapshotId == nativeSnapshotId && output.files == files &&
        output.scripts == scripts && output.merges == merges &&
        output.acknowledgedCapabilities == acknowledgedCapabilities
    ) { "配置转换不能修改处理流程或兼容性确认" }
}
