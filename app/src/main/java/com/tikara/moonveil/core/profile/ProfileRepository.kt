package com.tikara.moonveil.core.profile

import android.content.Context
import androidx.core.net.toUri
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigRepository
import com.tikara.moonveil.core.config.ConfigSource
import com.tikara.moonveil.core.diagnostics.OperationReport
import com.tikara.moonveil.core.pipeline.ConfigGenerationPipeline
import com.tikara.moonveil.core.runtime.RuntimeLog
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.runtime.RuntimeUpdate
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class ProfileRepository(context: Context) {
    private val app = context.applicationContext
    private val scheduler = ProfileScheduler(app)
    private val configs = ConfigRepository(app)
    val profiles = configs.library.map { library -> library.documents.filter { it.source != null } }

    suspend fun migrate() = withContext(Dispatchers.IO) {
        migration.withLock {
            val store = ProfileStore(app.moonveilDataStore)
            val profiles = store.previousProfiles.first()
            if (profiles.isEmpty()) return@withLock
            OperationReport.record("migration") { report ->
                val failures = mutableMapOf<String, Int>()
                report.stage = "profiles"
                report.data.put("profiles", profiles.size)
                for (profile in profiles) {
                    try {
                        val document = profile.copy(nativeSnapshotId = null)
                        val previous = configs.find(profile.id)
                        if (previous == null) {
                            val file = profile.nativeSnapshotId?.let { File(app.filesDir, it) }
                            if (file != null && file.isFile) configs.saveSnapshot(document, file.readBytes(), "profile")
                            else configs.save(document, "profile")
                        } else {
                            check(previous.source != null) { "同名标识已用于本地配置" }
                        }
                        store.migrated(profile.id)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        val type = error.javaClass.simpleName
                        failures[type] = failures.getOrDefault(type, 0) + 1
                        RuntimeLog.append("error", "迁移订阅失败 · ${profile.name} · $type")
                    }
                }
                report.data.put("migrated", profiles.size - failures.values.sum()).put("errors", org.json.JSONObject(failures))
                report.partial = failures.isNotEmpty()
            }
        }
    }

    suspend fun save(document: ConfigDocument): ConfigDocument {
        val source = requireNotNull(document.source)
        require(if (source.remote) !source.location.toUri().host.isNullOrBlank()
            else source.location.startsWith("content://") || File(source.location).isAbsolute
        ) { "请填写有效的订阅地址或选择配置文件" }
        val saved = configs.save(document, "profile")
        scheduler.schedule(saved)
        return saved
    }

    suspend fun delete(document: ConfigDocument) {
        require(RuntimeMonitor.status.value.session?.profileId != document.id) { "请先停止正在使用的配置" }
        configs.delete(document.id)
        scheduler.schedule(document.copy(source = null))
    }

    suspend fun update(document: ConfigDocument) = withContext(Dispatchers.IO) {
        val source = requireNotNull(document.source)
        val raw = readSource(source)
        val updated = document.copy(source = source.copy(lastUpdatedAt = System.currentTimeMillis()))
        saveContent(updated, raw, "update")
    }

    private fun readSource(source: ConfigSource): String =
        if (source.remote) download(source) else {
            val input = if (source.location.startsWith("content://")) {
                app.contentResolver.openInputStream(source.location.toUri()) ?: error("无法读取配置文件")
            } else File(source.location).inputStream()
            input.bufferedReader().use { it.readText() }
        }

    suspend fun scheduleAll() {
        migrate()
        scheduler.reconcile(profiles.first(), com.tikara.moonveil.core.resource.ResourceRepository(app).resources.first())
    }

    suspend fun readContent(document: ConfigDocument): String = configs.raw(document)

    internal suspend fun saveContent(document: ConfigDocument, raw: String, source: String) = withContext(Dispatchers.IO) {
        val bytes = raw.encodeToByteArray()
        if (configs.matchesSnapshot(document, bytes)) return@withContext
        val running = RuntimeMonitor.status.value.session
        val tun = running?.profileId == document.id && running.tunEnabled
        ConfigGenerationPipeline(app).validateNative(document, raw, tun)
        val saved = configs.saveSnapshot(document, bytes, source)
        RuntimeMonitor.updates.emit(RuntimeUpdate.Profile(saved.id, saved.revision))
    }

    private fun download(source: ConfigSource): String {
        val url = URL(source.location)
        require(url.protocol == "https" || url.protocol == "http")
        val connection = if (source.throughProxy) {
            val session = requireNotNull(RuntimeMonitor.status.value.session) { "请先启动代理" }
            val inbound = session.localProxies.firstOrNull { !it.socks }
                ?: error("运行中的配置没有本机 HTTP 或混合入站")
            url.openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress(inbound.host, inbound.port)))
        } else url.openConnection()
        connection as HttpURLConnection
        return try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/json, text/yaml, text/plain, application/octet-stream")
            if (source.userAgent.isNotBlank()) connection.setRequestProperty("User-Agent", source.userAgent)
            if (connection.responseCode !in 200..299) throw IOException("订阅下载失败 · HTTP ${connection.responseCode}")
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        val migration = Mutex()
    }
}
