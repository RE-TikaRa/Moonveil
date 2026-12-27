package com.tikara.moonveil.core.clash

import android.net.Uri
import com.tikara.moonveil.core.config.string
import com.tikara.moonveil.core.model.ConnectionInfo
import com.tikara.moonveil.core.model.CoreStatistics
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.model.LogEntry
import com.tikara.moonveil.core.model.ProxyGroup
import com.tikara.moonveil.core.model.RuleInfo
import com.tikara.moonveil.core.model.ProviderInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.Proxy

class MihomoControllerClient(
    private val baseUrl: String,
    private val secret: String,
    private val core: CoreType,
    private val connectTimeoutMillis: Int = 10_000,
    private val readTimeoutMillis: Int = 10_000,
) : MihomoController {
    suspend fun version(): String = JSONObject(request("GET", "/version")).getString("version")

    suspend fun delay(name: String): Long {
        val target = Uri.encode("https://www.gstatic.com/generate_204")
        return JSONObject(request("GET", "/proxies/${Uri.encode(name)}/delay?timeout=5000&url=$target"))
            .getLong("delay")
    }

    suspend fun closeAll() {
        request("DELETE", "/connections")
    }

    override suspend fun currentConfiguration(): String =
        request(method = "GET", path = "/configs")

    override suspend fun setMode(mode: String) {
        if (core == CoreType.Mihomo) {
            // Android cmfa builds omit PATCH /configs from the embedded controller.
            require(NativeCore.setMode(mode)) { "Mihomo 不支持此模式" }
            return
        }
        request(
            method = "PATCH",
            path = "/configs",
            body = JSONObject().put("mode", mode).toString(),
        )
    }

    override suspend fun proxyGroups(): List<ProxyGroup> =
        decodeProxyGroups(JSONObject(request(method = "GET", path = "/proxies")))

    internal fun decodeProxyGroups(root: JSONObject): List<ProxyGroup> {
        val proxies = root.optJSONObject("proxies") ?: return emptyList()
        val entries = proxies.keys().asSequence().associateWith { proxies.getJSONObject(it) }
        val nodes = entries.filterValues {
            !it.has("all") && it.optString("type") !in setOf("Direct", "Reject", "RejectDrop", "Compatible", "Pass")
        }.keys
        fun members(name: String, visited: MutableSet<String>): List<String> {
            if (!visited.add(name)) return emptyList()
            if (name in nodes) return listOf(name)
            return entries[name]?.optJSONArray("all")?.toStringList().orEmpty().flatMap { members(it, visited) }
        }
        val delays = entries.mapNotNull { (name, proxy) ->
            val history = proxy.optJSONArray("history")
            history?.optJSONObject(history.length() - 1)?.optLong("delay")?.let { name to if (it > 0) it else -1L }
        }.toMap()
        return entries.map { (name, item) ->
            val proxies = item.optJSONArray("all")?.toStringList().orEmpty()
            ProxyGroup(
                name = name,
                type = item.optString("type"),
                now = item.optString("now").ifBlank { null },
                proxies = proxies,
                delays = delays.filterKeys { it in proxies },
                testable = members(name, mutableSetOf()),
                hidden = item.optBoolean("hidden"),
            )
        }.filter { it.name.isNotBlank() && it.proxies.isNotEmpty() }
    }

    override suspend fun rules(): List<RuleInfo> =
        parseArrayList(request(method = "GET", path = "/rules")) { item ->
            RuleInfo(
                type = item.optString("type"),
                payload = item.optString("payload"),
                policy = item.optString("proxy"),
                hitCount = item.optJSONObject("extra")?.takeUnless { it.isNull("hitCount") }?.getLong("hitCount"),
            )
        }

    override suspend fun connections(): List<ConnectionInfo> = connectionSnapshot().second

    suspend fun connectionSnapshot(): Pair<CoreStatistics, List<ConnectionInfo>> {
        val root = JSONObject(request(method = "GET", path = "/connections"))
        val stats = CoreStatistics(
            root.optLong("uploadTotal"), root.optLong("downloadTotal"),
            root.optLong("memory").takeIf { it > 0 },
        )
        val values = root.optJSONArray("connections") ?: return stats to emptyList()
        return stats to buildList(values.length()) {
            repeat(values.length()) { index ->
                val item = values.optJSONObject(index) ?: return@repeat
                val metadata = item.optJSONObject("metadata") ?: JSONObject()
                val host = metadata.string("host").orEmpty()
                val ip = metadata.string("destinationIP").orEmpty()
                val port = metadata.optInt("destinationPort")
                val destination = host.ifEmpty { ip }.ifEmpty { metadata.string("destination").orEmpty() }
                val path = metadata.string("processPath").orEmpty()
                // libbox formats AndroidPlatform's package and user name together in processPath.
                val owner = path.substringBefore(" (")
                val process = metadata.string("process").orEmpty()
                val packageName = when {
                    core == CoreType.Mihomo && path.isEmpty() -> process
                    core == CoreType.SingBox && owner.isNotBlank() && path == "$owner ($owner)" -> owner
                    else -> ""
                }
                add(
                    ConnectionInfo(
                        id = item.optString("id"),
                        source = address(metadata.string("sourceIP").orEmpty(), metadata.optInt("sourcePort")),
                        destination = address(destination, port),
                        host = host,
                        destinationIp = ip,
                        destinationPort = port,
                        packageName = packageName,
                        processName = process,
                        processPath = if (core == CoreType.SingBox) path.substringBefore(" (").takeIf { it.startsWith('/') }.orEmpty() else path,
                        inboundUser = metadata.string("inboundUser").orEmpty(),
                        destinationAsn = metadata.string("destinationIPASN").orEmpty(),
                        rulePayload = item.string("rulePayload").orEmpty(),
                        network = metadata.optString("network"),
                        startedAt = item.optString("start"),
                        chains = item.optJSONArray("chains")?.toStringList().orEmpty(),
                        rule = item.optString("rule"),
                        upload = item.optLong("upload"),
                        download = item.optLong("download"),
                    ),
                )
            }
        }
    }

    private fun address(host: String, port: Int) = when {
        host.isEmpty() || port == 0 -> host
        ':' in host && !host.startsWith('[') -> "[$host]:$port"
        else -> "$host:$port"
    }

    override suspend fun logs(): List<LogEntry> = RuntimeLog.entries.value

    fun streamLogs(): HttpURLConnection = open("/logs?level=debug").apply { readTimeout = 0 }

    fun readLogs(stream: HttpURLConnection) {
        stream.inputStream.bufferedReader().useLines { lines ->
            lines.forEach { line ->
                val item = JSONObject(line)
                RuntimeLog.append(item.optString("type", "info"), item.getString("payload"))
            }
        }
    }

    override suspend fun providers(): List<ProviderInfo> {
        return listOf("proxies", "rules").flatMap { type ->
            val root = JSONObject(request(method = "GET", path = "/providers/$type"))
            val values = root.optJSONObject("providers") ?: return@flatMap emptyList()
            buildList(values.length()) {
                val keys = values.keys()
                while (keys.hasNext()) {
                    val name = keys.next()
                    val item = values.optJSONObject(name) ?: continue
                    add(
                        ProviderInfo(
                            name = name,
                            type = type,
                            vehicleType = item.optString("vehicleType"),
                            updatedAt = item.optString("updatedAt").ifBlank { null },
                        ),
                    )
                }
            }
        }
    }

    override suspend fun updateProvider(type: String, name: String) {
        request(
            method = "PUT",
            path = "/providers/${Uri.encode(type)}/${Uri.encode(name)}",
        )
    }

    override suspend fun selectProxy(group: String, proxy: String) {
        request(
            method = "PUT",
            path = "/proxies/${Uri.encode(group)}",
            body = JSONObject().put("name", proxy).toString(),
        )
    }

    override suspend fun closeConnection(id: String) {
        request(method = "DELETE", path = "/connections/${Uri.encode(id)}")
    }

    private fun open(path: String) =
        (URL(baseUrl.trimEnd('/') + path).openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
            connectTimeout = connectTimeoutMillis
            readTimeout = readTimeoutMillis
            useCaches = false
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            if (secret.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $secret")
            }
        }

    private suspend fun request(
        method: String,
        path: String,
        body: String? = null,
    ): String = withContext(Dispatchers.IO) {
        val connection = open(path).apply {
            requestMethod = method
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }

        try {
            if (body != null) {
                connection.outputStream.bufferedWriter().use { writer ->
                    writer.write(body)
                }
            }

            val responseCode = connection.responseCode
            val response = if (responseCode in 200..299) {
                connection.inputStream.bufferedReader().use { it.readText() }
            } else {
                connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            }

            if (responseCode !in 200..299) {
                throw IOException("Mihomo controller returned HTTP $responseCode: $response")
            }

            response
        } finally {
            connection.disconnect()
        }
    }

    private fun <T> parseArrayList(raw: String, mapper: (JSONObject) -> T): List<T> {
        val array = JSONObject(raw).optJSONArray("rules") ?: return emptyList()
        return buildList(array.length()) {
            repeat(array.length()) { index ->
                array.optJSONObject(index)?.let { add(mapper(it)) }
            }
        }
    }

    private fun org.json.JSONArray.toStringList(): List<String> =
        buildList(length()) {
            repeat(length()) { index ->
                optString(index).takeIf(String::isNotBlank)?.let(::add)
            }
        }
}
