package com.tikara.moonveil.core.xray

import com.tikara.moonveil.core.engine.command
import com.tikara.moonveil.core.engine.output
import com.tikara.moonveil.core.model.CoreType
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal class XrayCommandController(
    private val libraries: File,
    private val configuration: File,
) {
    private val directory = requireNotNull(configuration.parentFile)

    suspend fun version(): String = command(libraries, CoreType.Xray, directory, "version").output().lineSequence().first()

    suspend fun dashboard(): XrayDashboard = withContext(Dispatchers.IO) {
        val root = JSONObject(configuration.readText())
        val groups = root.optJSONObject("routing")?.optJSONArray("balancers")
        val selectors = buildMap {
            repeat(groups?.length() ?: 0) { index ->
                val group = requireNotNull(groups).getJSONObject(index)
                val names = group.getJSONArray("selector")
                put(group.getString("tag"), List(names.length()) { names.getString(it) })
            }
        }
        val result = command(
            libraries, CoreType.Xray, directory, "moonveil-status", grpcServer(root), *selectors.keys.toTypedArray(),
        ).apply {
            if (root.has("observatory") || root.has("burstObservatory")) environment()["MOONVEIL_OBSERVATORY"] = "1"
        }.output()
        XrayDashboard(JSONObject(result), selectors)
    }

    suspend fun select(balancer: String, outbound: String) {
        api("bo", "-b", balancer, "--", outbound)
    }

    suspend fun restartLogger() {
        api("restartlogger")
    }

    private suspend fun api(method: String, vararg args: String) = withContext(Dispatchers.IO) {
        val server = grpcServer(JSONObject(configuration.readText()))
        command(libraries, CoreType.Xray, directory, "api", method, "-s", server, "-t", "5", *args).output()
    }

    private fun grpcServer(root: JSONObject): String {
        val listener = root.getJSONObject("api").getString("listen")
        return if (listener.startsWith('/')) "unix://$listener" else listener
    }
}
