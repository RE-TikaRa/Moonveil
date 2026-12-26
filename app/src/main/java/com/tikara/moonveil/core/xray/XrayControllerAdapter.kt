package com.tikara.moonveil.core.xray

import com.tikara.moonveil.core.model.CoreStatistics
import com.tikara.moonveil.core.model.ProxyGroup
import com.tikara.moonveil.core.model.RuleInfo
import org.json.JSONObject

internal class XrayDashboard(
    private val data: JSONObject,
    private val selectors: Map<String, List<String>>,
    private val destinations: Map<String, String>,
) {
    val stats: CoreStatistics
        get() {
            var up = 0L
            var down = 0L
            for (counter in data.objects("traffic")) {
                when (counter.getString("name").substringAfterLast(">>>")) {
                    "uplink" -> up += counter.optLong("value")
                    "downlink" -> down += counter.optLong("value")
                }
            }
            return CoreStatistics(
                upload = up,
                download = down,
                memory = data.getLong("memory"),
                uptimeSeconds = data.getLong("uptime"),
                inbounds = data.tags("inbounds"),
                outbounds = data.tags("outbounds"),
            )
        }

    val groups: List<ProxyGroup>
        get() {
            val selected = data.getJSONObject("selected")
            val tags = data.tags("outbounds")
            val delays = data.objects("observations").associate {
                it.getString("outbound_tag") to if (it.optBoolean("alive")) it.optLong("delay") else -1L
            }
            return selectors.map { (name, prefixes) ->
                val members = prefixes.flatMap { prefix -> tags.filter { it.startsWith(prefix) } }.distinct()
                ProxyGroup(name, "Balancer", selected.optString(name).ifEmpty { null }, members, delays)
            }
        }

    val rules: List<RuleInfo>
        get() = data.objects("rules").map { item ->
            val tag = item.optString("ruleTag")
            RuleInfo("Xray", tag, item.optString("tag").ifBlank { destinations[tag].orEmpty() }, 0)
        }

    private fun JSONObject.tags(key: String): List<String> {
        val values = optJSONArray(key) ?: return emptyList()
        return List(values.length()) { values.getString(it) }
    }

    private fun JSONObject.objects(key: String): List<JSONObject> {
        val values = optJSONArray(key) ?: return emptyList()
        return List(values.length()) { values.getJSONObject(it) }
    }
}
