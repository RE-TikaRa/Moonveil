package com.tikara.moonveil.core.config

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.runtime.CoreSessionStore
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONObject

class ConfigRepository(context: Context) {
    private val app = context.applicationContext
    private val database = MoonveilDatabaseProvider.get(app)
    private val dao = database.configDocumentDao()

    val documents: Flow<List<ConfigDocument>> = dao.observeDocuments().map { entities ->
        entities.map { ConfigCodec.decode(ConfigMigration.migrate(it.payloadJson)) }
    }.flowOn(Dispatchers.Default)

    fun revisions(documentId: String) = dao.observeRevisions(documentId)

    fun rawSnapshots(documentId: String) = dao.observeRawSnapshots(documentId)

    suspend fun find(id: String): ConfigDocument? = dao.findDocument(id)?.let {
        ConfigCodec.decode(ConfigMigration.migrate(it.payloadJson))
    }

    suspend fun save(document: ConfigDocument, source: String = "editor"): ConfigDocument = database.withTransaction {
        ConfigValidator.validate(document).requireValid()
        val previous = dao.findDocument(document.id)
        check(document.revision == (previous?.revision ?: 0L)) { "配置已有新版本，请重新打开后编辑" }
        document.nativeSnapshotId?.let { id ->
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

    internal suspend fun saveSnapshot(document: ConfigDocument, bytes: ByteArray, source: String): ConfigDocument =
        withContext(Dispatchers.IO + NonCancellable) {
            ConfigValidator.validate(document).requireValid()
            val id = UUID.randomUUID().toString()
            val path = "raw-configs/${document.id}/$id.${document.targetCore.configExtension}"
            val file = File(app.filesDir, path)
            file.parentFile?.mkdirs()
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
            file.writeBytes(bytes)
            try {
                database.withTransaction {
                    dao.insertRawSnapshot(RawConfigSnapshotEntity(
                        id, document.id, document.targetCore.name, path, hash, source, System.currentTimeMillis(),
                    ))
                    save(document.copy(nativeSnapshotId = id), source)
                }
            } catch (error: Exception) {
                file.delete()
                throw error
            }
        }

    suspend fun raw(document: ConfigDocument): String = snapshot(document).decodeToString()

    private suspend fun snapshot(document: ConfigDocument): ByteArray = withContext(Dispatchers.IO) {
        val id = requireNotNull(document.nativeSnapshotId) { "请先更新订阅" }
        val entry = requireNotNull(dao.rawSnapshot(document.id, id)) { "找不到配置原文" }
        require(entry.coreType == document.targetCore.name) { "配置原文与目标核心不匹配" }
        File(app.filesDir, entry.filePath).readBytes()
    }

    suspend fun restore(document: ConfigDocument, revision: Long): ConfigDocument {
        val entry = requireNotNull(dao.findRevision(document.id, revision)) { "找不到配置版本" }
        val previous = ConfigCodec.decode(ConfigMigration.migrate(entry.payloadJson))
        if (previous.nativeSnapshotId != null) raw(previous)
        return save(previous.copy(revision = document.revision), "restore:$revision")
    }

    suspend fun duplicate(document: ConfigDocument): ConfigDocument {
        val copy = document.copy(id = UUID.randomUUID().toString(), name = "${document.name} · 副本",
            revision = 0, source = null, nativeSnapshotId = null)
        return if (document.nativeSnapshotId != null) saveSnapshot(copy, snapshot(document), "copy") else save(copy, "copy")
    }

    suspend fun normalize(document: ConfigDocument): ConfigDocument = withContext(Dispatchers.IO) {
        val imported = RawConfigImporter().import(raw(document), document.targetCore, document.name)
        save(imported.copy(name = "${document.name} · 编排", platformPolicy = document.platformPolicy), "normalize")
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
    }

    private fun readFile(uri: Uri) = app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        ?: error("无法读取文件")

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
