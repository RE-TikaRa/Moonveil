package com.tikara.moonveil.core.backup

import com.tikara.moonveil.core.config.ConfigCodec
import com.tikara.moonveil.core.config.ConfigDocumentEntity
import com.tikara.moonveil.core.config.ConfigMigration
import com.tikara.moonveil.core.config.ConfigRevisionEntity
import com.tikara.moonveil.core.config.ConfigValidator
import com.tikara.moonveil.core.config.ManagedResourceEntity
import com.tikara.moonveil.core.config.ManagedResourceRevisionEntity
import com.tikara.moonveil.core.config.RawConfigSnapshotEntity
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.resource.ResourceKind
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

internal data class BackupArchive(
    val revisions: List<ConfigRevisionEntity>,
    val snapshots: List<RawConfigSnapshotEntity>,
    val resources: List<ManagedResourceEntity>,
    val versions: List<ManagedResourceRevisionEntity>,
    val preferences: JSONObject,
) {
    private val content = buildMap {
        for (item in snapshots) put(item.filePath, item.sha256)
        for (item in resources) if (item.localPath != null) put(item.localPath, requireNotNull(item.sha256))
        for (item in versions) if (item.localPath != null) put(item.localPath, requireNotNull(item.sha256))
    }

    fun documents(): List<ConfigDocumentEntity> {
        val heads = mutableMapOf<String, ConfigDocumentEntity>()
        val originals = snapshots.associateBy { it.id }
        val keys = mutableSetOf<Pair<String, Long>>()
        for (entry in revisions) {
            val document = ConfigCodec.decode(ConfigMigration.migrate(entry.payloadJson))
            ConfigValidator.validate(document).requireValid()
            require(document.id == entry.documentId && document.revision == entry.revision && entry.revision > 0)
            require(keys.add(entry.documentId to entry.revision)) { "配置版本重复" }
            for (id in document.snapshots) {
                val snapshot = requireNotNull(originals[id]) { "缺少配置文件 · ${document.name}" }
                require(snapshot.documentId == document.id && snapshot.coreType == document.targetCore.name)
            }
            if ((heads[document.id]?.revision ?: 0L) < document.revision) {
                heads[document.id] = ConfigDocumentEntity(document.id, document.schemaVersion, document.revision,
                    document.name, document.targetCore.name, ConfigCodec.encode(document), entry.createdAt)
            }
        }
        require(originals.size == snapshots.size && snapshots.all { it.documentId in heads })
        val ids = resources.map { it.id }.toSet()
        require(ids.size == resources.size && versions.all { it.resourceId in ids && it.revision > 0 })
        require(versions.map { it.resourceId to it.revision }.toSet().size == versions.size) { "资源版本重复" }
        return heads.values.toList()
    }

    fun write(root: File, target: File) {
        val data = JSONObject()
            .put("revisions", JSONArray(revisions.map {
                JSONObject().put("config", it.payloadJson).put("source", it.source).put("time", it.createdAt)
            }))
            .put("snapshots", JSONArray(snapshots.map {
                JSONObject().put("id", it.id).put("document", it.documentId).put("core", it.coreType)
                    .put("sha256", it.sha256).put("source", it.source).put("time", it.createdAt)
            }))
            .put("resources", JSONArray(resources.map {
                JSONObject().put("id", it.id).put("kind", it.kind).put("name", it.name).put("type", it.type)
                    .put("url", it.url).put("interval", it.updateIntervalMinutes).put("headers", it.headersJson)
                    .put("etag", it.etag).put("modified", it.lastModified).put("version", it.version)
                    .put("sha256", it.sha256).put("success", it.lastSuccessAt).put("failure", it.lastFailure).put("time", it.updatedAt)
            }))
            .put("versions", JSONArray(versions.map {
                JSONObject().put("id", it.resourceId).put("revision", it.revision).put("sha256", it.sha256)
                    .put("time", it.createdAt).put("error", it.error)
            }))
            .put("preferences", preferences)
            .toString().encodeToByteArray()
        val manifest = JSONObject().put("version", FORMAT).put("createdAt", System.currentTimeMillis())
            .put("sha256", MessageDigest.getInstance("SHA-256").digest(data).toHexString())
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toString().encodeToByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("library.json"))
            zip.write(data)
            zip.closeEntry()
            for ((path, hash) in content.entries.distinctBy { it.value }) {
                zip.putNextEntry(ZipEntry("content/$hash"))
                val digest = MessageDigest.getInstance("SHA-256")
                DigestInputStream(File(root, path).inputStream(), digest).use { it.copyTo(zip) }
                check(digest.digest().toHexString() == hash) { "备份源文件已改变 · $path" }
                zip.closeEntry()
            }
        }
    }

    companion object {
        private const val FORMAT = 2

        fun read(source: File, stage: File, availableBytes: Long = Long.MAX_VALUE): BackupArchive = ZipFile(source).use { zip ->
            val entries = zip.entries().asSequence().map { it.name }.toList()
            require(entries.size == entries.distinct().size) { "备份包含重复文件" }
            fun bytes(path: String): ByteArray {
                val entry = requireNotNull(zip.getEntry(path)) { "备份缺少 $path" }
                require(entry.size in 1..Runtime.getRuntime().maxMemory() / 8) { "备份索引过大" }
                return zip.getInputStream(entry).use { it.readBytes() }
            }
            val manifest = JSONObject(bytes("manifest.json").decodeToString())
            require(manifest.getInt("version") == FORMAT) { "不支持此备份格式" }
            val data = bytes("library.json")
            val digest = MessageDigest.getInstance("SHA-256")
            require(digest.digest(data).toHexString() == manifest.getString("sha256")) { "备份索引校验失败" }
            val json = data.decodeToString()
            ConfigCodec.checkJsonDepth(json)
            val library = decode(JSONObject(json), stage.name)
            library.documents()
            val names = setOf("manifest.json", "library.json") + library.content.values.map { "content/$it" }
            require(names == entries.toSet()) { "备份文件与索引不一致" }
            var remaining = availableBytes
            for ((path, hash) in library.content) {
                val entry = requireNotNull(zip.getEntry("content/$hash"))
                val file = File(stage, path.removePrefix("${stage.name}/"))
                require(entry.size in 0..remaining) { "没有足够的空间恢复备份" }
                remaining -= entry.size
                file.parentFile?.mkdirs()
                DigestInputStream(zip.getInputStream(entry), digest).use { input ->
                    file.outputStream().use { input.copyTo(it) }
                }
                require(digest.digest().toHexString() == hash) { "配置或资源文件校验失败" }
            }
            library
        }

        private fun decode(root: JSONObject, folder: String): BackupArchive {
            fun JSONObject.id(key: String) = UUID.fromString(getString(key)).toString()
            fun JSONObject.value(key: String) = if (isNull(key)) null else getString(key)
            fun JSONObject.hash() = value("sha256")?.also {
                require(it.matches(Regex("[0-9a-f]{64}"))) { "无效的文件摘要" }
            }
            fun items(name: String): List<JSONObject> {
                val array = root.getJSONArray(name)
                return List(array.length()) { array.getJSONObject(it) }
            }
            return BackupArchive(
                revisions = items("revisions").map {
                    val payload = it.getString("config")
                    val doc = ConfigCodec.decode(ConfigMigration.migrate(payload))
                    ConfigRevisionEntity(doc.id, doc.revision, payload, it.getString("source"), it.getLong("time"))
                },
                snapshots = items("snapshots").map {
                    val id = it.id("id")
                    val core = CoreType.valueOf(it.getString("core"))
                    RawConfigSnapshotEntity(id, it.id("document"), core.name, "$folder/raw/$id.${core.configExtension}",
                        requireNotNull(it.hash()), it.getString("source"), it.getLong("time"))
                },
                resources = items("resources").map { item ->
                    val id = item.id("id")
                    val hash = item.hash()
                    val headers = JSONObject(item.getString("headers"))
                    val url = item.getString("url")
                    val type = item.getString("type")
                    val kind = ResourceKind.valueOf(item.getString("kind"))
                    val interval = item.getLong("interval")
                    require(java.net.URI(url).scheme in setOf("http", "https") ||
                        kind == ResourceKind.Geo && type in kind.formats && url == "local:$type" && hash != null && interval == 0L)
                    ManagedResourceEntity(id, kind.name, item.getString("name"),
                        type, url, interval, headers.toString(),
                        hash?.let { "$folder/resources/$id/$it" }, item.value("etag"), item.value("modified"),
                        item.value("version"), hash, item.optLong("success").takeIf { it > 0 },
                        item.value("failure"), item.getLong("time"))
                },
                versions = items("versions").map { item ->
                    val id = item.id("id")
                    val hash = item.hash()
                    ManagedResourceRevisionEntity(id, item.getLong("revision"), hash?.let { "$folder/resources/$id/$it" },
                        hash, item.getLong("time"), item.value("error"))
                },
                preferences = root.getJSONObject("preferences"),
            )
        }
    }
}
