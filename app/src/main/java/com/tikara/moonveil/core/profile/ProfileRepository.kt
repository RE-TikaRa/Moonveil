package com.tikara.moonveil.core.profile

import android.content.Context
import androidx.core.net.toUri
import com.tikara.moonveil.core.config.Age
import com.tikara.moonveil.core.config.isAgeConfig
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

internal fun ConfigSource.withHeaders(usage: String?, interval: String?, first: Boolean): ConfigSource {
    val info = usage.orEmpty().split(';').associate { entry ->
        entry.substringBefore('=').trim().lowercase() to entry.substringAfter('=', "").trim().toLongOrNull()?.takeIf { it >= 0 }
    }
    val hours = interval?.trim()?.toLongOrNull()?.takeIf { it in 1..Long.MAX_VALUE / 3_600_000 }
    return copy(
        intervalMinutes = if (first && useServerInterval && intervalMinutes == 0L && hours != null) hours * 60 else intervalMinutes,
        upload = info["upload"],
        download = info["download"],
        total = info["total"]?.takeIf { it > 0 },
        expiresAt = info["expire"]?.takeIf { it in 1..Long.MAX_VALUE / 1000 }?.times(1000),
    )
}

internal fun openSubscription(url: URL, throughProxy: Boolean): HttpURLConnection {
    require(url.protocol == "https" || url.protocol == "http")
    val connection = if (throughProxy) {
        val session = requireNotNull(RuntimeMonitor.status.value.session) { "请先启动代理" }
        val inbound = session.localProxies.firstOrNull { !it.socks }
            ?: error("运行中的配置没有本机 HTTP 或混合入站")
        url.openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress(inbound.host, inbound.port)))
    } else url.openConnection()
    return (connection as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 15_000
    }
}

class ProfileRepository(context: Context) {
    private val app = context.applicationContext
    private val scheduler = ProfileScheduler(app)
    private val configs = ConfigRepository(app)
    val profiles = configs.library.map { it.profiles }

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

    private fun validateSource(document: ConfigDocument) {
        val source = requireNotNull(document.source)
        require(if (source.remote) !source.location.toUri().host.isNullOrBlank()
            else source.location.startsWith("content://") || File(source.location).isAbsolute
        ) { "请填写有效的订阅地址或选择配置文件" }
    }

    suspend fun save(document: ConfigDocument): ConfigDocument {
        validateSource(document)
        val saved = configs.save(document, "profile")
        scheduler.schedule(saved)
        return saved
    }

    internal suspend fun applySource(document: ConfigDocument) {
        validateSource(document)
        val previous = configs.find(document.id)?.source
        val source = requireNotNull(document.source)
        if (document.nativeSnapshotId == null || previous == null || previous.location != source.location ||
            previous.userAgent != source.userAgent || previous.identity != source.identity || previous.throughProxy != source.throughProxy) {
            update(document, applying = true)
        } else save(document)
    }

    suspend fun delete(document: ConfigDocument) {
        require(RuntimeMonitor.status.value.session?.profileId != document.id) { "请先停止正在使用的配置" }
        configs.delete(document.id)
        scheduler.schedule(document.copy(source = null))
    }

    suspend fun update(document: ConfigDocument, applying: Boolean = false) = withContext(Dispatchers.IO) {
        val source = requireNotNull(document.source)
        val (bytes, metadata) = if (source.remote) download(source, document.nativeSnapshotId == null) else {
            val input = if (source.location.startsWith("content://")) {
                configs.openFile(source.location.toUri())
            } else File(source.location).inputStream()
            input.use { it.readBytes() } to source
        }
        val raw = if (bytes.decodeToString(0, minOf(bytes.size, 40)).isAgeConfig()) {
            val key = requireNotNull(source.identity) { "请在订阅高级选项中选择 age 身份文件" }
            val input = configs.openFile(key.toUri())
            Age.decrypt(bytes, input.use { it.readBytes() })
        } else bytes.decodeToString(throwOnInvalidSequence = true)
        val updated = document.copy(source = metadata)
        saveContent(updated, raw, "update", source != metadata, applying)
        if (applying || source.intervalMinutes != metadata.intervalMinutes) scheduler.schedule(updated)
    }

    suspend fun scheduleAll() {
        migrate()
        scheduler.reconcile(profiles.first(), com.tikara.moonveil.core.resource.ResourceRepository(app).resources.first())
    }

    internal suspend fun saveContent(
        document: ConfigDocument,
        raw: String,
        source: String,
        metadataChanged: Boolean = false,
        applying: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        val bytes = raw.encodeToByteArray()
        val unchanged = configs.matchesSnapshot(document, bytes)
        if (unchanged && !applying) {
            if (metadataChanged) configs.save(document, "subscription")
            return@withContext
        }
        val running = RuntimeMonitor.status.value.session
        val tun = running?.profileId == document.id && running.tunEnabled
        ConfigGenerationPipeline(app).validateNative(document, raw, tun)
        val next = if (source == "update") document.copy(
            source = requireNotNull(document.source).copy(lastUpdatedAt = System.currentTimeMillis())
        ) else document
        val saved = if (unchanged) configs.save(next, "subscription") else configs.saveSnapshot(next, bytes, source)
        RuntimeMonitor.updates.emit(RuntimeUpdate.Profile(saved.id, saved.revision))
    }

    private fun download(source: ConfigSource, first: Boolean): Pair<ByteArray, ConfigSource> {
        val connection = openSubscription(URL(source.location), source.throughProxy)
        return try {
            connection.setRequestProperty("Accept", "application/json, text/yaml, text/plain, application/octet-stream")
            if (source.userAgent.isNotBlank()) connection.setRequestProperty("User-Agent", source.userAgent)
            if (connection.responseCode !in 200..299) throw IOException("订阅下载失败 · HTTP ${connection.responseCode}")
            val metadata = source.withHeaders(connection.getHeaderField("subscription-userinfo"),
                connection.getHeaderField("profile-update-interval"), first)
            connection.inputStream.use { it.readBytes() } to metadata
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        val migration = Mutex()
    }
}
