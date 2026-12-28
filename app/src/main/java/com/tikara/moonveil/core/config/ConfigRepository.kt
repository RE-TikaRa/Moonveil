package com.tikara.moonveil.core.config

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.tikara.moonveil.R
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.runtime.CoreSessionStore
import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class UnreadableDocument(val id: String, val name: String, val revision: Long)

internal data class ConfigLibrary(
    val documents: List<ConfigDocument> = emptyList(),
    val unreadable: List<UnreadableDocument> = emptyList(),
) {
    val profiles = documents.filter { it.source != null }.sortedWith(compareBy(ConfigDocument::name, ConfigDocument::id))

    companion object {
        fun read(entries: List<ConfigDocumentEntity>): ConfigLibrary {
            val unreadable = mutableListOf<UnreadableDocument>()
            val documents = entries.mapNotNull { entry ->
                try {
                    entry.decode()
                } catch (_: Exception) {
                    unreadable += UnreadableDocument(entry.id, entry.name, entry.revision)
                    null
                }
            }
            return ConfigLibrary(documents, unreadable)
        }
    }
}

private fun ConfigDocumentEntity.decode(): ConfigDocument {
    val document = ConfigCodec.decode(ConfigMigration.migrate(payloadJson))
    require(document.id == id && document.revision == revision) { "配置内容与版本记录不一致" }
    return document
}

class ConfigRepository(context: Context) {
    private val app = context.applicationContext
    private val database = MoonveilDatabaseProvider.get(app)
    private val dao = database.configDocumentDao()

    internal val library = dao.observeDocuments().map { ConfigLibrary.read(it) }.flowOn(Dispatchers.Default)

    fun revisions(documentId: String) = dao.observeRevisions(documentId)

    fun rawSnapshots(documentId: String) = dao.observeRawSnapshots(documentId)

    suspend fun find(id: String): ConfigDocument? = dao.findDocument(id)?.decode()

    internal fun providerDirectory(id: String) = File(app.noBackupFilesDir, "providers/${UUID.fromString(id)}")

    internal data class RemoteFile(val name: String, val provider: JSONObject, val path: String, val cache: File)

    internal fun remoteFiles(document: ConfigDocument, config: JSONObject) = buildList {
        val directory = providerDirectory(document.id)
        for (section in listOf("proxy-providers", "rule-providers")) {
            val providers = config.optJSONObject(section) ?: continue
            for (name in providers.keys()) {
                val provider = providers.getJSONObject(name)
                if (provider.optString("type") != "http") continue
                val category = if (section == "proxy-providers") "proxies" else "rules"
                val extension = if (category == "rules") provider.string("format") ?: "yaml" else "yaml"
                val path = provider.string("path")?.removePrefix("./") ?: "providers/$category/${Uri.encode(name)}.$extension"
                val key = listOf(section, name, provider.getString("url"), provider.optString("header"), document.files[path])
                val hash = MessageDigest.getInstance("SHA-256").digest(org.json.JSONArray(key).toString().encodeToByteArray())
                add(RemoteFile(name, provider, path, File(directory, hash.toHexString())))
            }
        }
    }

    internal suspend fun cachedFiles(document: ConfigDocument): Map<String, File> = withContext(Dispatchers.IO) {
        if (document.targetCore != CoreType.Mihomo || document.nativeSnapshotId == null ||
            !providerDirectory(document.id).isDirectory) return@withContext emptyMap()
        val config = parseNativeConfig(raw(document), document.targetCore)
        val cached = mutableMapOf<String, File>()
        for ((_, _, path, file) in remoteFiles(document, config)) {
            if (!file.isFile || !document.validFilePath(path)) continue
            if (document.files.keys.any { path == it || path.startsWith("$it/") || it.startsWith("$path/") }) continue
            if (cached.keys.none { path.startsWith("$it/") || it.startsWith("$path/") }) cached.putIfAbsent(path, file)
        }
        cached
    }

    internal suspend fun profileFile(document: ConfigDocument, path: String): File {
        val snapshot = document.files[path]
        return if (snapshot != null) snapshotFile(document, snapshot) else cachedFiles(document).getValue(path)
    }

    suspend fun save(document: ConfigDocument, source: String = "editor"): ConfigDocument = database.withTransaction {
        ConfigValidator.validate(document).requireValid()
        val previous = dao.findDocument(document.id)
        check(document.revision == (previous?.revision ?: 0L)) { "配置已有新版本，请重新打开后编辑" }
        for (id in document.snapshots) {
            check(dao.rawSnapshot(document.id, id)?.coreType == document.targetCore.name) { "配置原文与目标核心不匹配" }
        }
        val next = document.copy(schemaVersion = CURRENT_CONFIG_SCHEMA, revision = document.revision + 1)
        val payload = ConfigCodec.encode(next)
        val now = System.currentTimeMillis()
        dao.upsertDocument(ConfigDocumentEntity(
            next.id, next.schemaVersion, next.revision, next.name, next.targetCore.name, payload, now,
        ))
        dao.insertRevision(ConfigRevisionEntity(next.id, next.revision, payload, source, now))
        next
    }

    suspend fun saveNative(document: ConfigDocument, raw: String, source: String): ConfigDocument =
        withContext(Dispatchers.IO) {
            parseNativeConfig(raw, document.targetCore)
            saveSnapshot(document, raw.encodeToByteArray(), source)
        }

    internal suspend fun matchesSnapshot(document: ConfigDocument, bytes: ByteArray): Boolean {
        val snapshot = dao.rawSnapshot(document.id, document.nativeSnapshotId ?: return false) ?: return false
        val file = File(app.filesDir, snapshot.filePath)
        return file.isFile && file.length() == bytes.size.toLong() && file.readBytes().contentEquals(bytes)
    }

    internal suspend fun saveSnapshot(document: ConfigDocument, bytes: ByteArray, source: String) =
        storeFiles(document, source, listOf(null)) { bytes.inputStream() }

    private suspend fun storeFiles(
        document: ConfigDocument,
        source: String,
        names: List<String?>,
        open: suspend (String?) -> InputStream,
    ) = withContext(Dispatchers.IO + NonCancellable) {
        ConfigValidator.validate(document).requireValid()
        val written = mutableListOf<File>()
        try {
            val entries = names.associateWith { name ->
                val id = UUID.randomUUID().toString()
                val path = "raw-configs/${document.id}/$id.${document.targetCore.configExtension}"
                val file = File(app.filesDir, path)
                file.parentFile?.mkdirs()
                written += file
                val digest = MessageDigest.getInstance("SHA-256")
                DigestInputStream(open(name), digest).use { input ->
                    file.outputStream().use { input.copyTo(it) }
                }
                val hash = digest.digest().toHexString()
                RawConfigSnapshotEntity(id, document.id, document.targetCore.name, path, hash, source, System.currentTimeMillis())
            }
            database.withTransaction {
                val files = document.files.toMutableMap()
                for ((name, entry) in entries) {
                    dao.insertRawSnapshot(entry)
                    if (name != null) files[name] = entry.id
                }
                save(document.copy(nativeSnapshotId = entries[null]?.id ?: document.nativeSnapshotId, files = files), source)
            }
        } catch (error: Exception) {
            written.forEach { it.delete() }
            throw error
        }
    }

    internal suspend fun snapshotFile(document: ConfigDocument, id: String): File {
        val entry = requireNotNull(dao.rawSnapshot(document.id, id)) { "缺少配置文件" }
        require(entry.coreType == document.targetCore.name) { "配置文件与目标核心不匹配" }
        return File(app.filesDir, entry.filePath)
    }

    suspend fun raw(document: ConfigDocument): String = snapshot(document).decodeToString()

    private suspend fun snapshot(document: ConfigDocument): ByteArray = withContext(Dispatchers.IO) {
        snapshotFile(document, requireNotNull(document.nativeSnapshotId) { "请先更新订阅" }).readBytes()
    }

    internal suspend fun importFile(document: ConfigDocument, path: String, uri: Uri) =
        storeFiles(document, "file", listOf(path)) { openFile(uri) }

    internal suspend fun putFile(document: ConfigDocument, path: String, bytes: ByteArray) =
        storeFiles(document, "file", listOf(path)) { bytes.inputStream() }

    internal suspend fun changePath(document: ConfigDocument, path: String, target: String? = null, replace: Boolean = false): ConfigDocument {
        val files = document.files
        val selected = files.filterKeys { it == path || it.startsWith("$path/") }
        require(selected.isNotEmpty()) { "找不到关联文件" }
        val remaining = files - selected.keys
        if (target == null) return save(document.copy(files = remaining), "remove")
        require(target != path && !target.startsWith("$path/")) { "不能移入自身目录" }
        require((replace && path in files || target !in files) && files.keys.none { it.startsWith("$target/") }) {
            "目标文件或目录已存在"
        }
        val renamed = selected.mapKeys { (key, _) -> target + key.removePrefix(path) }
        return save(document.copy(files = remaining + renamed), "rename")
    }

    internal suspend fun exportFile(document: ConfigDocument, path: String, destination: Uri) = withContext(Dispatchers.IO) {
        profileFile(document, path).inputStream().use { input ->
            output(destination).use { input.copyTo(it) }
        }
    }

    suspend fun restore(id: String, currentRevision: Long, revision: Long): ConfigDocument = withContext(Dispatchers.IO) {
        val entry = requireNotNull(dao.findRevision(id, revision)) { "找不到配置版本" }
        val previous = ConfigCodec.decode(ConfigMigration.migrate(entry.payloadJson))
        require(previous.id == id && previous.revision == revision) { "配置内容与版本记录不一致" }
        for (snapshot in previous.snapshots) check(snapshotFile(previous, snapshot).isFile) { "缺少配置文件" }
        save(previous.copy(revision = currentRevision), "restore:$revision")
    }

    suspend fun duplicate(document: ConfigDocument): ConfigDocument {
        val copy = document.copy(id = UUID.randomUUID().toString(), name = app.getString(R.string.copy_name, document.name),
            revision = 0, source = null, nativeSnapshotId = null, files = emptyMap())
        val main = document.nativeSnapshotId ?: return save(copy, "copy")
        return storeFiles(copy, "copy", document.files.keys.toList() + listOf(null)) { path ->
            snapshotFile(document, if (path == null) main else document.files.getValue(path)).inputStream()
        }
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        val paths = database.withTransaction {
            val files = dao.snapshotPaths(id)
            dao.deleteRevisions(id)
            dao.deleteRawSnapshots(id)
            dao.deleteDocument(id)
            files
        }
        CoreSessionStore(app.moonveilDataStore).forget(id)
        paths.forEach { File(app.filesDir, it).delete() }
        val providers = providerDirectory(id)
        if (providers.exists() && !providers.deleteRecursively()) throw java.io.IOException("无法清理配置的资源缓存")
    }

    internal fun openFile(uri: Uri) = app.contentResolver.openInputStream(uri) ?: error("无法读取文件")

    private fun readFile(uri: Uri) = openFile(uri).use { it.readBytes() }

    private fun output(uri: Uri) = app.contentResolver.openOutputStream(uri, "wt") ?: error("无法写入文件")

    suspend fun generateIdentity(destination: Uri) = withContext(Dispatchers.IO) {
        output(destination).use { Age.generate(it) }
    }

    suspend fun export(documentId: String, destination: Uri, recipient: Uri? = null) = withContext(Dispatchers.IO) {
        val document = requireNotNull(find(documentId)) { "找不到配置" }
        val bytes = if (document.nativeSnapshotId != null) snapshot(document) else ConfigCodec.encode(document).encodeToByteArray()
        val data = if (recipient == null) bytes else Age.encrypt(bytes, readFile(recipient))
        output(destination).use { it.write(data) }
    }

    suspend fun import(source: Uri, coreType: CoreType, identity: Uri? = null): ConfigDocument? = withContext(Dispatchers.IO) {
        val data = readFile(source)
        val raw = when {
            identity != null -> Age.decrypt(data, readFile(identity))
            data.decodeToString(0, minOf(data.size, 40)).isAgeConfig() -> return@withContext null
            else -> data.decodeToString(throwOnInvalidSequence = true)
        }
        val json = if (raw.trimStart().startsWith('{')) {
            ConfigCodec.checkJsonDepth(raw)
            JSONObject(raw)
        } else null
        if (json != null && (json.has("schemaVersion") || json.has("targetCore"))) {
            val document = ConfigCodec.decode(ConfigMigration.migrate(raw))
            require(document.nativeSnapshotId == null) { "请导入配置原文或完整备份" }
            save(document.copy(id = UUID.randomUUID().toString(), source = null, revision = 0), "import")
        } else {
            val name = source.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.removeSuffix(".age")
                ?.takeIf { it.isNotBlank() } ?: coreType.name
            saveNative(ConfigDocument(name = name, targetCore = coreType), raw, "import")
        }
    }
}
