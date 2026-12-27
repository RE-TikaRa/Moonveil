package com.tikara.moonveil.core.resource

import android.content.Context
import android.net.Uri
import com.tikara.moonveil.core.clash.NativeCore
import androidx.room.withTransaction
import com.tikara.moonveil.core.config.ConfigRepository
import com.tikara.moonveil.core.config.parseNativeConfig
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.profile.ProfileScheduler
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.runtime.RuntimeUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import com.tikara.moonveil.core.config.ManagedResourceDao
import com.tikara.moonveil.core.config.ManagedResourceEntity
import com.tikara.moonveil.core.config.ManagedResourceRevisionEntity
import com.tikara.moonveil.core.config.MoonveilDatabaseProvider
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

enum class ResourceKind(val formats: List<String>) {
    ProxyProvider(listOf("yaml")),
    RuleProvider(listOf("yaml", "text", "mrs", "json", "srs")),
    Geo(listOf("geoip.dat", "geosite.dat", "country.mmdb", "ASN.mmdb")),
}

data class ManagedResource(
    val id: String = UUID.randomUUID().toString(),
    val kind: ResourceKind,
    val name: String,
    val type: String,
    val url: String,
    val updateIntervalMinutes: Long = 0,
    val headers: Map<String, String> = emptyMap(),
    val localPath: String? = null,
    val etag: String? = null,
    val lastModified: String? = null,
    val version: String? = null,
    val sha256: String? = null,
    val lastSuccessAt: Long? = null,
    val lastFailure: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
)

internal val ManagedResource.localGeo get() = kind == ResourceKind.Geo && url == "local:$type"

class ResourceRepository(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val database = MoonveilDatabaseProvider.get(appContext)
    private val dao: ManagedResourceDao = database.managedResourceDao()

    val resources: Flow<List<ManagedResource>> = dao.observeResources().map { entities ->
        entities.map(::toModel)
    }

    fun revisions(resourceId: String): Flow<List<ManagedResourceRevisionEntity>> =
        dao.observeRevisions(resourceId)

    suspend fun save(resource: ManagedResource) {
        require(URL(resource.url).protocol in setOf("http", "https")) { "请输入 HTTP 或 HTTPS 地址" }
        require(resource.updateIntervalMinutes >= 0)
        dao.upsertResource(toEntity(resource))
        ProfileScheduler(appContext).schedule(resource)
    }

    suspend fun delete(resource: ManagedResource) = withContext(Dispatchers.IO) {
        val library = ConfigRepository(appContext).library.first()
        require(library.unreadable.isEmpty()) { "有配置无法读取，请恢复后再检查资源引用" }
        val linked = library.documents.filter { doc ->
            doc.providers.any { it.id == resource.id } || doc.geoResources.any { it.id == resource.id }
        }
        require(linked.isEmpty()) { "正在使用此资源 · ${linked.joinToString { it.name }}" }
        require(RuntimeMonitor.status.value.session?.resourceIds?.contains(resource.id) != true) { "运行中的配置仍在使用此资源" }
        val files = database.withTransaction {
            val files = dao.revisionPaths(resource.id)
            dao.deleteResource(resource.id)
            dao.deleteRevisions(resource.id)
            files
        }
        ProfileScheduler(appContext).schedule(resource.copy(updateIntervalMinutes = 0))
        files.forEach { File(appContext.filesDir, it).delete() }
    }

    suspend fun importGeo(type: String, uri: Uri) = withContext(Dispatchers.IO) {
        require(type in ResourceKind.Geo.formats)
        val previous = resources.first().singleOrNull { it.localGeo && it.type == type }
        val resource = previous ?: ManagedResource(kind = ResourceKind.Geo, name = type, type = type, url = "local:$type")
        val folder = File(appContext.filesDir, "resources/${resource.id}").apply { mkdirs() }
        val temporary = File.createTempFile("import-", ".tmp", folder)
        try {
            requireNotNull(appContext.contentResolver.openInputStream(uri)) { "无法读取 $type" }.use { input ->
                temporary.outputStream().use { input.copyTo(it) }
            }
            require(NativeCore.verifyGeo(temporary.path, type)) { "$type 格式无效或缺少核心所需的数据" }
            record(previous, resource.storeFile(temporary))
        } finally {
            temporary.delete()
        }
    }

    suspend fun refresh(resource: ManagedResource): ManagedResource = withContext(Dispatchers.IO) {
        val folder = File(appContext.filesDir, "resources/${resource.id}").apply { mkdirs() }
        val existing = resource.localPath?.let { File(appContext.filesDir, it) }?.takeIf(File::isFile)
        val temporary = File.createTempFile("download-", ".tmp", folder)
        val updated = try {
            val connection = (URL(resource.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                if (existing != null) {
                    resource.etag?.let { setRequestProperty("If-None-Match", it) }
                    resource.lastModified?.let { setRequestProperty("If-Modified-Since", it) }
                }
                resource.headers.forEach { (name, value) -> setRequestProperty(name, value) }
            }
            try {
                val now = System.currentTimeMillis()
                if (connection.responseCode == HttpURLConnection.HTTP_NOT_MODIFIED && existing != null) {
                    resource.copy(lastSuccessAt = now, lastFailure = null, updatedAt = now)
                } else {
                    if (connection.responseCode !in 200..299) throw IOException("下载失败 · HTTP ${connection.responseCode}")
                    connection.inputStream.use { input -> temporary.outputStream().use { input.copyTo(it) } }
                    validateFile(temporary, resource)
                    resource.storeFile(temporary).copy(
                        etag = connection.getHeaderField("ETag"),
                        lastModified = connection.getHeaderField("Last-Modified"),
                        version = connection.getHeaderField("X-Resource-Version"),
                    )
                }
            } finally {
                connection.disconnect()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            record(resource, resource.copy(lastFailure = error.message ?: "更新失败", updatedAt = System.currentTimeMillis()))
            throw error
        } finally {
            temporary.delete()
        }
        record(resource, updated)
        updated
    }

    private fun ManagedResource.storeFile(temporary: File): ManagedResource {
        val hash = sha256(temporary)
        val target = File(temporary.parentFile, hash)
        if (!target.exists()) Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        val now = System.currentTimeMillis()
        return copy(localPath = target.relativeTo(appContext.filesDir).invariantSeparatorsPath,
            sha256 = hash, lastSuccessAt = now, updatedAt = now, lastFailure = null)
    }

    private fun validateFile(file: File, resource: ManagedResource) {
        require(file.length() > 0) { "资源文件为空" }
        val prefix = file.inputStream().use { input -> ByteArray(4).also { input.read(it) } }.decodeToString()
        require(!prefix.startsWith("<")) { "下载结果为网页" }
        if (resource.kind == ResourceKind.Geo) return
        when (resource.type.lowercase()) {
            "srs", "binary" -> require(prefix.startsWith("SRS")) { "无效的 SRS 规则集" }
            "json", "source" -> JSONObject(file.readText()).getJSONArray("rules")
            "yaml", "yml" -> {
                val root = parseNativeConfig(file.readText(), CoreType.Mihomo)
                root.getJSONArray(if (resource.kind == ResourceKind.ProxyProvider) "proxies" else "payload")
            }
        }
    }

    suspend fun restore(resource: ManagedResource, version: ManagedResourceRevisionEntity) {
        require(version.resourceId == resource.id && version.error == null)
        val path = requireNotNull(version.localPath)
        check(File(appContext.filesDir, path).isFile) { "找不到资源版本" }
        record(resource, resource.copy(localPath = path, sha256 = version.sha256, etag = null,
            lastModified = null, version = null, lastFailure = null, updatedAt = System.currentTimeMillis()))
    }

    private suspend fun record(previous: ManagedResource?, updated: ManagedResource) {
        val changed = previous?.sha256 != updated.sha256
        database.withTransaction {
            check(dao.findResource(updated.id)?.updatedAt == previous?.updatedAt) { "资源已变更，请刷新后重试" }
            dao.upsertResource(toEntity(updated))
            if (changed || updated.lastFailure != null) {
                dao.insertRevision(ManagedResourceRevisionEntity(
                    updated.id, (dao.latestRevision(updated.id) ?: 0) + 1,
                    updated.localPath, updated.sha256, updated.updatedAt, updated.lastFailure,
                ))
            }
        }
        if (changed) RuntimeMonitor.updates.emit(RuntimeUpdate.Resource(updated.id))
    }

    private fun toEntity(resource: ManagedResource) = ManagedResourceEntity(
        id = resource.id,
        kind = resource.kind.name,
        name = resource.name,
        type = resource.type,
        url = resource.url,
        updateIntervalMinutes = resource.updateIntervalMinutes,
        headersJson = JSONObject(resource.headers).toString(),
        localPath = resource.localPath,
        etag = resource.etag,
        lastModified = resource.lastModified,
        version = resource.version,
        sha256 = resource.sha256,
        lastSuccessAt = resource.lastSuccessAt,
        lastFailure = resource.lastFailure,
        updatedAt = resource.updatedAt,
    )

    private fun toModel(entity: ManagedResourceEntity) = ManagedResource(
        id = entity.id,
        kind = ResourceKind.valueOf(entity.kind),
        name = entity.name,
        type = entity.type,
        url = entity.url,
        updateIntervalMinutes = entity.updateIntervalMinutes,
        headers = JSONObject(entity.headersJson).let { value ->
            buildMap { value.keys().forEach { key -> put(key, value.optString(key)) } }
        },
        localPath = entity.localPath,
        etag = entity.etag,
        lastModified = entity.lastModified,
        version = entity.version,
        sha256 = entity.sha256,
        lastSuccessAt = entity.lastSuccessAt,
        lastFailure = entity.lastFailure,
        updatedAt = entity.updatedAt,
    )

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }
}
