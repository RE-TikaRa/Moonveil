package com.tikara.moonveil.core.clash

import android.net.Uri
import com.tikara.moonveil.core.model.ConnectionInfo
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

class MihomoControllerClient(
    private val baseUrl: String,
    private val secret: String,
    private val connectTimeoutMillis: Int = 10_000,
    private val readTimeoutMillis: Int = 10_000,
) : MihomoController {
    override suspend fun currentConfiguration(): String =
        request(method = "GET", path = "/configs")

    override suspend fun patchConfiguration(payload: String) {
        request(method = "PATCH", path = "/configs", body = payload)
    }

    override suspend fun setMode(mode: String) {
        request(
            method = "PATCH",
            path = "/configs",
            body = JSONObject().put("mode", mode).toString(),
        )
    }

    override suspend fun proxyGroups(): List<ProxyGroup> =
        parseObjectList(request(method = "GET", path = "/proxies")) { item ->
            val proxies = item.optJSONArray("all")?.toStringList().orEmpty()
            ProxyGroup(
                name = item.optString("name"),
                type = item.optString("type"),
                now = item.optString("now").ifBlank { null },
                proxies = proxies,
            )
        }.filter { it.name.isNotBlank() }

    override suspend fun rules(): List<RuleInfo> =
        parseArrayList(request(method = "GET", path = "/rules")) { item ->
            RuleInfo(
                type = item.optString("type"),
                payload = item.optString("payload"),
                policy = item.optString("proxy"),
                hitCount = item.optLong("hitCount"),
            )
        }

    override suspend fun connections(): List<ConnectionInfo> {
        val root = JSONObject(request(method = "GET", path = "/connections"))
        val values = root.optJSONArray("connections") ?: return emptyList()
        return buildList(values.length()) {
            repeat(values.length()) { index ->
                val item = values.optJSONObject(index) ?: return@repeat
                val metadata = item.optJSONObject("metadata")
                add(
                    ConnectionInfo(
                        id = item.optString("id"),
                        source = metadata?.optString("sourceIP").orEmpty(),
                        destination = metadata?.optString("destination").orEmpty(),
                        chains = item.optJSONArray("chains")?.toStringList().orEmpty(),
                        rule = item.optString("rule"),
                        upload = item.optLong("upload"),
                        download = item.optLong("download"),
                    ),
                )
            }
        }
    }

    override suspend fun logs(): List<LogEntry> =
        parseLineList(request(method = "GET", path = "/logs?level=info"))

    override suspend fun providers(): List<ProviderInfo> {
        return listOf("proxy", "rule").flatMap { type ->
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

    private suspend fun request(
        method: String,
        path: String,
        body: String? = null,
    ): String = withContext(Dispatchers.IO) {
        val connection = (URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMillis
            readTimeout = readTimeoutMillis
            useCaches = false
            setRequestProperty("Accept", "application/json")
            if (secret.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $secret")
            }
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

    private fun <T> parseObjectList(raw: String, mapper: (JSONObject) -> T): List<T> {
        val root = JSONObject(raw)
        val result = root.optJSONObject("proxies") ?: return emptyList()
        return buildList(result.length()) {
            val keys = result.keys()
            while (keys.hasNext()) {
                val value = result.optJSONObject(keys.next()) ?: continue
                add(mapper(value))
            }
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

    private fun parseLineList(raw: String): List<LogEntry> =
        raw.lineSequence()
            .filter(String::isNotBlank)
            .mapNotNull { line ->
                runCatching {
                    val item = JSONObject(line)
                    LogEntry(
                        level = item.optString("type", item.optString("level")),
                        message = item.optString("payload", item.optString("message")),
                    )
                }.getOrNull()
            }
            .toList()

    private fun org.json.JSONArray.toStringList(): List<String> =
        buildList(length()) {
            repeat(length()) { index ->
                optString(index).takeIf(String::isNotBlank)?.let(::add)
            }
        }
}
