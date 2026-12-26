package com.tikara.moonveil.core.diagnostics

import com.tikara.moonveil.core.config.ConfigValidationException
import com.tikara.moonveil.core.generator.UnsupportedCapabilityException
import com.tikara.moonveil.core.runtime.RuntimeLog
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

internal class OperationReport {
    private val start = System.nanoTime()
    val data = JSONObject().put("time", System.currentTimeMillis())
    var stage = "start"
    var partial = false

    private fun finish(name: String, outcome: String) {
        data.put("stage", stage).put("outcome", outcome)
            .put("elapsedMillis", (System.nanoTime() - start) / 1_000_000)
        synchronized(latest) { latest[name] = data }
    }

    companion object {
        private val latest = mutableMapOf<String, JSONObject>()

        fun snapshot() = synchronized(latest) { JSONObject(latest) }

        suspend fun <T> record(name: String, operation: suspend (OperationReport) -> T): T {
            val report = OperationReport()
            try {
                val result = operation(report)
                report.finish(name, if (report.partial) "partial" else "success")
                return result
            } catch (cancelled: CancellationException) {
                report.finish(name, "cancelled")
                throw cancelled
            } catch (error: Exception) {
                val issues = when (error) {
                    is UnsupportedCapabilityException -> error.issues
                    is ConfigValidationException -> error.issues
                    else -> emptyList()
                }
                report.data.put("errorType", error.javaClass.simpleName)
                if (issues.isNotEmpty()) {
                    report.data.put("issueCount", issues.size)
                        .put("fields", JSONArray(issues.take(20).map { RuntimeLog.redact(it.path) }))
                }
                report.finish(name, "failed")
                throw error
            }
        }
    }
}
