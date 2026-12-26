package com.tikara.moonveil.core.backup

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import org.json.JSONArray

internal class WebDavClient(
    private val url: String,
    private val username: String,
    private val password: String,
) {
    private data class Index(val names: List<String>, val etag: String?)

    private fun index(): Index? {
        require(url.endsWith('/')) { "远程历史需要 WebDAV 目录地址" }
        return request("GET", "moonveil-index.json") { connection ->
            if (connection.responseCode == 404) return@request null
            checkResponse(connection)
            val index = connection.inputStream.bufferedReader().use { JSONArray(it.readText()) }
            val names = List(index.length()) { index.getString(it) }
            require(names.all { remoteName.matches(it) } && names.distinct().size == names.size) { "WebDAV 备份目录无效" }
            Index(names, connection.getHeaderField("ETag"))
        }
    }

    fun history(): List<String> = index()?.names.orEmpty()

    fun upload(backup: File): List<String> {
        val collection = url.endsWith('/')
        if (collection) require(remoteName.matches(backup.name)) { "备份名称无效" }
        val previous = if (collection) index() else null
        request("PUT", if (collection) backup.name else "") { connection ->
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(backup.length())
            connection.setRequestProperty("Content-Type", "application/zip")
            if (collection) connection.setRequestProperty("If-None-Match", "*")
            connection.outputStream.use { stream -> backup.inputStream().use { it.copyTo(stream) } }
            checkResponse(connection)
        }
        if (!collection) return emptyList()
        val names = listOf(backup.name) + previous?.names.orEmpty()
        request("PUT", "moonveil-index.json") { connection ->
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            if (previous == null) connection.setRequestProperty("If-None-Match", "*")
            else if (previous.etag != null) connection.setRequestProperty("If-Match", previous.etag)
            connection.outputStream.bufferedWriter().use { it.write(JSONArray(names).toString()) }
            checkResponse(connection)
        }
        return names
    }

    fun download(target: File) = request("GET", "") { connection ->
        checkResponse(connection)
        connection.inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
    }

    private fun <T> request(method: String, name: String, action: (HttpURLConnection) -> T): T {
        val address = URL(url + name)
        require(address.protocol in setOf("http", "https")) { "WebDAV 地址需要使用 HTTP 或 HTTPS" }
        val connection = address.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.useCaches = false
            connection.instanceFollowRedirects = false
            if (username.isNotBlank()) {
                val credentials = Base64.getEncoder().encodeToString("$username:$password".encodeToByteArray())
                connection.setRequestProperty("Authorization", "Basic $credentials")
            }
            return action(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun checkResponse(connection: HttpURLConnection) {
        val code = connection.responseCode
        if (code == 412) throw IOException("WebDAV · HTTP 412 · 远程备份已更新，请刷新历史记录")
        if (code !in 200..299) throw IOException("WebDAV · HTTP $code")
    }

    private companion object {
        val remoteName = Regex("moonveil-[0-9]+\\.zip")
    }
}
