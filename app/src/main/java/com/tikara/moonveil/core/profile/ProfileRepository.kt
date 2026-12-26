package com.tikara.moonveil.core.profile

import android.content.Context
import androidx.core.net.toUri
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigRepository
import com.tikara.moonveil.core.config.ConfigSource
import com.tikara.moonveil.core.diagnostics.OperationReport
import com.tikara.moonveil.core.model.Profile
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
    val profiles = configs.library.map { library -> library.documents.mapNotNull { it.profile() } }

    private fun ConfigDocument.profile(): Profile? {
        val info = source ?: return null
        val location = info.location
        return Profile(
            id = id,
            name = name,
            source = if (location.startsWith("https://") || location.startsWith("http://")) {
                Profile.Source.Url(location)
            } else Profile.Source.File(location),
            coreType = info.core,
            updateIntervalMinutes = info.intervalMinutes,
            snapshotId = nativeSnapshotId,
            lastUpdatedAt = info.lastUpdatedAt,
            userAgent = info.userAgent,
            throughProxy = info.throughProxy,
        )
    }

    private fun Profile.document(existing: ConfigDocument?): ConfigDocument {
        val location = when (val value = source) {
            is Profile.Source.Url -> value.value
            is Profile.Source.File -> value.path
        }
        return (existing ?: ConfigDocument(id = id, name = name, targetCore = coreType)).copy(
            name = name, targetCore = coreType,
            source = ConfigSource(location, coreType, updateIntervalMinutes, userAgent, throughProxy, lastUpdatedAt),
        )
    }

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
                        val document = profile.document(null)
                        val previous = configs.find(profile.id)
                        if (previous == null) {
                            val file = profile.snapshotId?.let { File(app.filesDir, it) }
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

    suspend fun save(profile: Profile) {
        val current = configs.find(profile.id)
        require(current?.nativeSnapshotId == profile.snapshotId) { "订阅有新版本，请重新编辑" }
        if (profile.source is Profile.Source.Url) {
            val url = profile.source.value.toUri()
            require(url.scheme in setOf("http", "https") && !url.host.isNullOrBlank()) { "请填写有效的订阅地址" }
        }
        configs.save(profile.document(current), "profile")
        scheduler.schedule(profile)
    }

    suspend fun delete(profile: Profile) {
        require(RuntimeMonitor.status.value.session?.profileId != profile.id) { "请先停止正在使用的配置" }
        configs.delete(profile.id)
        scheduler.schedule(profile.copy(updateIntervalMinutes = 0))
    }

    suspend fun update(profile: Profile) = withContext(Dispatchers.IO) {
        val document = requireNotNull(configs.find(profile.id))
        require(profile == document.profile()) { "订阅来源已变化，请刷新后重试" }
        val raw = when (val source = profile.source) {
            is Profile.Source.File -> {
                val input = if (source.path.startsWith("content://")) {
                    app.contentResolver.openInputStream(source.path.toUri()) ?: error("无法读取配置文件")
                } else File(source.path).inputStream()
                input.bufferedReader().use { it.readText() }
            }
            is Profile.Source.Url -> download(source.value, profile)
        }
        val updated = document.copy(source = requireNotNull(document.source).copy(lastUpdatedAt = System.currentTimeMillis()))
        saveContent(updated, raw, "update")
    }

    suspend fun scheduleAll() {
        migrate()
        scheduler.reconcile(profiles.first(), com.tikara.moonveil.core.resource.ResourceRepository(app).resources.first())
    }

    suspend fun readContent(profile: Profile): String = configs.raw(requireNotNull(configs.find(profile.id)))

    suspend fun writeContent(profile: Profile, content: String) {
        val document = requireNotNull(configs.find(profile.id))
        require(document.nativeSnapshotId == profile.snapshotId) { "订阅内容已更新，请重新打开编辑器" }
        saveContent(document, content, "editor")
    }

    internal suspend fun saveContent(document: ConfigDocument, raw: String, source: String) = withContext(Dispatchers.IO) {
        val bytes = raw.encodeToByteArray()
        if (configs.matchesSnapshot(document, bytes)) return@withContext
        val running = RuntimeMonitor.status.value.session
        val tun = running?.profileId == document.id && running.tunEnabled
        ConfigGenerationPipeline(app).validateNative(document, raw, tun)
        val saved = configs.saveSnapshot(document, bytes, source)
        RuntimeMonitor.updates.emit(RuntimeUpdate.Profile(saved.id, saved.revision))
    }

    private fun download(address: String, profile: Profile): String {
        val url = URL(address)
        require(url.protocol == "https" || url.protocol == "http")
        val connection = if (profile.throughProxy) {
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
            if (profile.userAgent.isNotBlank()) connection.setRequestProperty("User-Agent", profile.userAgent)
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
