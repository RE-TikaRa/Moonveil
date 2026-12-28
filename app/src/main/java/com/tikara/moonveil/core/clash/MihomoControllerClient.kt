package com.tikara.moonveil.core.clash

import android.net.Uri
import com.tikara.moonveil.core.config.string
import com.tikara.moonveil.core.config.objects
import com.tikara.moonveil.core.generator.PROBE_URL
import com.tikara.moonveil.core.model.ConnectionInfo
import com.tikara.moonveil.core.model.CoreStatistics
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.model.GroupHealthCheck
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.model.LogEntry
import com.tikara.moonveil.core.model.ProxyGroup
import com.tikara.moonveil.core.model.RuleInfo
import com.tikara.moonveil.core.model.ProviderInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap

class MihomoControllerClient(
    private val baseUrl: String,
    private val secret: String,
    private val core: CoreType,
    private val connectTimeoutMillis: Int = 10_000,
    private val readTimeoutMillis: Int = 10_000,
    private val healthChecks: Map<String, GroupHealthCheck> = emptyMap(),
    private val subtitlePattern: Regex? = null,
) : MihomoController {
    suspend fun version(): String = JSONObject(request("GET", "/version")).getString("version")

    suspend fun delay(name: String, provider: String? = null, group: ProxyGroup? = null): Long {
        val path = if (provider == null) "/proxies/${Uri.encode(name)}/delay"
            else "/providers/proxies/${Uri.encode(provider)}/${Uri.encode(name)}/healthcheck"
        val url = Uri.encode(group?.testUrl ?: PROBE_URL)
        val expected = Uri.encode(group?.expectedStatus.orEmpty())
        return JSONObject(request("GET", "$path?timeout=5000&url=$url&expected=$expected")).getLong("delay")
    }

    suspend fun checkGroup(group: ProxyGroup): Map<String, Long> = coroutineScope {
        val check = healthChecks[group.name]
        val results = ConcurrentHashMap<String, Long>()
        val pending = group.groupTargets.toMutableSet()
        if (check != null) {
            val providers = proxyProviders()
            val tasks = check.providers.toMutableMap()
            if (providers.optJSONObject(group.name)?.string("vehicleType") == "Compatible") {
                tasks[group.name] = check.timeoutMillis
            }
            for ((name, timeout) in tasks) {
                val provider = providers.getJSONObject(name)
                val url = check.url ?: provider.string("testUrl") ?: continue
                val members = provider.objects("proxies")
                val targets = members.map { it.getString("name") }.filter { pending.remove(it) }
                val urls = healthChecks.values.filter { name in it.providers }.mapNotNull { it.url }.toSet() +
                    listOfNotNull(provider.string("testUrl"))
                val batches = (members.size.toLong() * urls.size + 9) / 10
                launch {
                    val path = "/providers/proxies/${Uri.encode(name)}"
                    request("GET", "$path/healthcheck", probeMillis = batches * timeout)
                    val updated = JSONObject(request("GET", path)).objects("proxies").associateBy { it.getString("name") }
                    for (tag in targets) results[tag] = updated[tag]?.lastDelay(url) ?: -1L
                }
            }
        }
        measureDelays(pending.toList(), { delay(it, group.providers[it], group) }) { tag, ms -> results[tag] = ms }
        results
    }

    private suspend fun proxyProviders() =
        JSONObject(request("GET", "/providers/proxies")).getJSONObject("providers")

    private fun JSONObject.lastDelay(url: String): Long? {
        val source = if (has("extra")) optJSONObject("extra")?.optJSONObject(url) else this
        val history = source?.optJSONArray("history") ?: return null
        val ms = history.optJSONObject(history.length() - 1)?.optLong("delay") ?: return null
        return if (ms > 0) ms else -1L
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

    override suspend fun proxyGroups(): List<ProxyGroup> {
        val root = JSONObject(request("GET", "/proxies"))
        val proxies = root.getJSONObject("proxies")
        val missing = core == CoreType.Mihomo && proxies.keys().asSequence().any { name ->
            proxies.getJSONObject(name).optJSONArray("all")?.toStringList()?.any { !proxies.has(it) } == true
        }
        val providers = if (missing) proxyProviders() else null
        return withContext(Dispatchers.Default) { decodeProxyGroups(root, providers) }
    }

    internal fun decodeProxyGroups(root: JSONObject, providers: JSONObject? = null): List<ProxyGroup> {
        val proxies = root.optJSONObject("proxies") ?: return emptyList()
        val entries = proxies.keys().asSequence().associateWithTo(mutableMapOf()) { proxies.getJSONObject(it) }
        val owners = mutableMapOf<String, String>()
        if (providers != null) for (name in providers.keys()) {
            val provider = providers.getJSONObject(name)
            if (provider.optString("vehicleType") == "Compatible") continue
            for (proxy in provider.objects("proxies")) {
                val tag = proxy.getString("name")
                if (entries.putIfAbsent(tag, proxy) == null) owners[tag] = name
            }
        }
        val nodes = entries.filterValues {
            !it.has("all") && it.optString("type") !in setOf("Direct", "Reject", "RejectDrop", "Compatible", "Pass", "PassRule")
        }.keys
        val titles = mutableMapOf<String, String>()
        val subtitles = nodes.associateWith { name ->
            val type = entries.getValue(name).optString("type")
            val match = subtitlePattern?.find(name) ?: return@associateWith type
            val title = name.removeRange(match.range).trim()
            if (title.isEmpty() || match.value.isBlank()) return@associateWith type
            titles[name] = title
            match.value.trim()
        }
        fun members(name: String, visited: MutableSet<String>): List<String> {
            if (!visited.add(name)) return emptyList()
            if (name in nodes) return listOf(name)
            return entries[name]?.optJSONArray("all")?.toStringList().orEmpty().flatMap { members(it, visited) }
        }
        return entries.filterValues { it.has("all") }.map { (name, item) ->
            val proxies = item.optJSONArray("all")?.toStringList().orEmpty()
            val check = healthChecks[name]
            val testUrl = check?.url ?: item.string("testUrl")
            val testable = members(name, mutableSetOf())
            val delays = proxies.mapNotNull { tag ->
                val proxy = entries[tag] ?: return@mapNotNull null
                val providerUrl = owners[tag]?.let { providers?.optJSONObject(it)?.string("testUrl") }
                proxy.lastDelay(check?.url ?: providerUrl ?: testUrl ?: PROBE_URL)?.let { tag to it }
            }.toMap()
            ProxyGroup(
                name = name,
                type = item.optString("type"),
                now = item.optString("now").ifBlank { null },
                proxies = proxies,
                delays = delays,
                testable = testable,
                groupTargets = if (check == null) testable else proxies.filter { it in nodes || entries[it]?.has("all") == true },
                providers = testable.mapNotNull { tag -> owners[tag]?.let { tag to it } }.toMap(),
                titles = titles,
                subtitles = subtitles,
                testUrl = testUrl,
                expectedStatus = healthChecks[name]?.expectedStatus ?: item.string("expectedStatus"),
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

    suspend fun statistics() = JSONObject(request("GET", "/connections")).statistics()

    private fun JSONObject.statistics() = CoreStatistics(
        optLong("uploadTotal"), optLong("downloadTotal"), optLong("memory").takeIf { it > 0 },
    )

    suspend fun connectionSnapshot(): Pair<CoreStatistics, List<ConnectionInfo>> {
        val root = JSONObject(request(method = "GET", path = "/connections"))
        val stats = root.statistics()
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
            values.keys().asSequence().sorted().map { name ->
                val item = values.getJSONObject(name)
                ProviderInfo(name, type, item.getString("vehicleType"), item.string("updatedAt")?.let(java.time.Instant::parse))
            }.toList()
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
            useCaches = false
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            if (secret.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $secret")
            }
        }

    private class ControllerError(val status: Int, response: String) :
        IOException("Mihomo controller returned HTTP $status: $response")

    private suspend fun request(
        method: String,
        path: String,
        body: String? = null,
        probeMillis: Long = 0,
    ): String = withContext(Dispatchers.IO) {
        val connection = open(path).apply {
            requestMethod = method
            readTimeout = (readTimeoutMillis + probeMillis).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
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
                throw ControllerError(responseCode, response)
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
