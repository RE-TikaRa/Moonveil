package com.tikara.moonveil.core.config

import org.json.JSONArray
import org.json.JSONObject

object ConfigMigration {
    fun migrate(raw: String): String {
        ConfigCodec.checkJsonDepth(raw)
        var document = JSONObject(raw)
        var version = document.optInt("schemaVersion", 1)
        while (version < CURRENT_CONFIG_SCHEMA) {
            document = when (version) {
                1 -> document.apply {
                    if (!has("merges")) put("merges", JSONArray())
                    if (!has("acknowledgedCapabilities")) put("acknowledgedCapabilities", JSONArray())
                    put("schemaVersion", 2)
                }
                2 -> document.apply {
                    val nodes = optJSONArray("nodes")
                    repeat(nodes?.length() ?: 0) { index ->
                        val node = requireNotNull(nodes).getJSONObject(index)
                        if (node.optString("protocol") == "Shadowsocks" && !node.has("cipher")) {
                            node.put("cipher", "aes-256-gcm")
                        }
                        if (node.optString("protocol") in listOf("Socks", "Http") &&
                            node.has("credential") && !node.has("username")
                        ) node.put("username", node.getString("credential"))
                    }
                    put("schemaVersion", 3)
                }
                else -> throw IllegalArgumentException("Unsupported configuration schema $version")
            }
            version = document.optInt("schemaVersion")
        }
        require(version == CURRENT_CONFIG_SCHEMA) { "Unsupported configuration schema $version" }
        return document.toString()
    }
}
