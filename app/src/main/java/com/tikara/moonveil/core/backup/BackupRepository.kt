package com.tikara.moonveil.core.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.tikara.moonveil.core.config.MoonveilDatabaseProvider
import com.tikara.moonveil.core.config.PendingPreferences
import com.tikara.moonveil.core.diagnostics.OperationReport
import com.tikara.moonveil.core.model.CoreState
import com.tikara.moonveil.core.profile.ProfileRepository
import com.tikara.moonveil.core.profile.ProfileScheduler
import com.tikara.moonveil.core.profile.moonveilDataStore
import com.tikara.moonveil.core.runtime.CoreSessionStore
import com.tikara.moonveil.core.runtime.RuntimeMonitor
import com.tikara.moonveil.core.runtime.RuntimeUpdate
import com.tikara.moonveil.core.settings.AppSettingsStore
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal class RestoreRuntimeException(val backup: String, cause: Exception) : IOException(cause.message, cause)

class BackupRepository(context: Context) {
    private val app = context.applicationContext
    private val database = MoonveilDatabaseProvider.get(app)
    private val dao = database.backupDao()
    private val settings = AppSettingsStore(app.moonveilDataStore)
    private val directory = File(app.filesDir, "backups")

    fun listLocalBackups(): List<File> = directory.listFiles().orEmpty()
        .filter { it.isFile && it.extension == "zip" }.sortedByDescending(File::lastModified)

    suspend fun createLocalBackup(): File = withContext(Dispatchers.IO) {
        lock.withLock { create("moonveil") }
    }

    private suspend fun create(prefix: String): File {
        directory.mkdirs()
        val output = File(directory, "$prefix-${System.currentTimeMillis()}.zip")
        val temp = File.createTempFile("archive-", ".tmp", directory)
        try {
            val archive = database.withTransaction {
                BackupArchive(dao.revisions(), dao.snapshots(), dao.resources(), dao.resourceRevisions(), settings.snapshot())
            }
            archive.write(app.filesDir, temp)
            Files.move(temp.toPath(), output.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return output
        } finally {
            temp.delete()
        }
    }

    suspend fun exportBackup(file: File, destination: Uri) = withContext(Dispatchers.IO) {
        val output = app.contentResolver.openOutputStream(destination, "wt") ?: error("无法写入备份")
        output.use { stream -> file.inputStream().use { it.copyTo(stream) } }
    }

    suspend fun restoreBackup(source: Uri, includeSettings: Boolean) = withContext(Dispatchers.IO) {
        val temp = File.createTempFile("backup-", ".zip", app.cacheDir)
        try {
            val input = app.contentResolver.openInputStream(source) ?: error("无法读取备份")
            input.use { stream -> temp.outputStream().use { stream.copyTo(it) } }
            restore(temp, includeSettings)
        } finally {
            temp.delete()
        }
    }

    suspend fun restore(file: File, includeSettings: Boolean) = withContext(Dispatchers.IO) {
        OperationReport.record("restore") { report -> restore(file, includeSettings, report) }
    }

    private suspend fun restore(file: File, includeSettings: Boolean, report: OperationReport) {
        report.stage = "archive"
        report.data.put("includeSettings", includeSettings)
        val (backup, request) = lock.withLock {
            val stage = Files.createTempDirectory(app.filesDir.toPath(), "library-").toFile()
            var committed = false
            try {
                val storage = app.getSystemService(android.os.storage.StorageManager::class.java)
                val available = storage.getAllocatableBytes(storage.getUuidForPath(stage))
                val archive = BackupArchive.read(file, stage, available)
                val documents = archive.documents()
                report.data.put("documents", documents.size).put("revisions", archive.revisions.size)
                    .put("snapshots", archive.snapshots.size).put("resources", archive.resources.size)
                report.stage = "preferences"
                val preferences = if (includeSettings) archive.preferences else settings.snapshot()
                settings.validateSnapshot(preferences)
                report.stage = "backup"
                val backup = create("pre-restore")
                check(RuntimeMonitor.status.value.state != CoreState.Starting) { "正在切换配置，请稍后恢复备份" }
                report.stage = "commit"
                withContext(NonCancellable) {
                    database.withTransaction {
                        dao.clearRevisions()
                        dao.clearSnapshots()
                        dao.clearDocuments()
                        dao.clearResourceRevisions()
                        dao.clearResources()
                        val configs = database.configDocumentDao()
                        val resources = database.managedResourceDao()
                        documents.forEach { configs.upsertDocument(it) }
                        archive.revisions.forEach { configs.insertRevision(it) }
                        archive.snapshots.forEach { configs.insertRawSnapshot(it) }
                        archive.resources.forEach { resources.upsertResource(it) }
                        archive.versions.forEach { resources.insertRevision(it) }
                        dao.stagePreferences(PendingPreferences(payload = preferences.toString()))
                    }
                    committed = true
                    report.stage = "reconcile"
                    backup.name to finishRestore()
                }
            } finally {
                if (!committed) stage.deleteRecursively()
            }
        }
        // The service also acquires the restore lock before generating its configuration.
        if (request != null) {
            report.stage = "activation"
            try {
                withTimeoutOrNull(90_000) { request.result.await() } ?: error("等待核心确认超时")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                request.result.cancel()
                throw RestoreRuntimeException(backup, error)
            }
        }
    }

    suspend fun recoverPendingRestore() = withContext(Dispatchers.IO) {
        lock.withLock { finishRestore() }
        Unit
    }

    private suspend fun finishRestore(): RuntimeUpdate.Restore? {
        val pending = dao.pendingPreferences() ?: return null
        settings.restore(JSONObject(pending.payload))
        val sessions = CoreSessionStore(app.moonveilDataStore)
        val last = sessions.lastRequest.first()
        if (last != null && database.configDocumentDao().findDocument(last.profileId) == null) sessions.forget(last.profileId)
        ProfileRepository(app).scheduleAll()
        ProfileScheduler(app).backup(settings.settings.first().autoBackupEnabled)
        dao.finishRestore()
        val session = RuntimeMonitor.status.value.session ?: return null
        val revision = database.configDocumentDao().findDocument(session.profileId)?.revision
        val request = RuntimeUpdate.Restore(session, revision)
        RuntimeMonitor.updates.emit(request)
        return request
    }

    suspend fun autoBackup(enabled: Boolean) {
        ProfileScheduler(app).backup(enabled)
        settings.setAutoBackup(enabled)
    }

    suspend fun history(url: String, username: String, password: String): List<String> = withContext(Dispatchers.IO) {
        remoteIndex(url, username, password).first
    }

    private fun remoteIndex(url: String, username: String, password: String): Pair<List<String>, String?> {
        require(url.endsWith('/')) { "远程历史需要 WebDAV 目录地址" }
        val connection = open(url + "moonveil-index.json", username, password, "GET")
        return try {
            if (connection.responseCode == 404) return emptyList<String>() to null
            checkResponse(connection)
            val index = connection.inputStream.bufferedReader().use { JSONArray(it.readText()) }
            val names = List(index.length()) { index.getString(it) }
            require(names.all { remoteName.matches(it) }) { "WebDAV 备份目录无效" }
            names to connection.getHeaderField("ETag")
        } finally {
            connection.disconnect()
        }
    }

    suspend fun uploadWebDav(url: String, username: String, password: String) = withContext(Dispatchers.IO) {
        val backup = createLocalBackup()
        val collection = url.endsWith('/')
        val connection = open(if (collection) url + backup.name else url, username, password, "PUT")
        try {
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(backup.length())
            connection.setRequestProperty("Content-Type", "application/zip")
            if (collection) connection.setRequestProperty("If-None-Match", "*")
            connection.outputStream.use { stream -> backup.inputStream().use { it.copyTo(stream) } }
            checkResponse(connection)
        } finally {
            connection.disconnect()
        }
        if (collection) {
            val (previous, etag) = remoteIndex(url, username, password)
            val index = open(url + "moonveil-index.json", username, password, "PUT")
            try {
                index.doOutput = true
                index.setRequestProperty("Content-Type", "application/json")
                if (etag != null) index.setRequestProperty("If-Match", etag)
                else if (previous.isEmpty()) index.setRequestProperty("If-None-Match", "*")
                index.outputStream.bufferedWriter().use { it.write(JSONArray(listOf(backup.name) + previous).toString()) }
                checkResponse(index)
            } finally {
                index.disconnect()
            }
        }
    }

    suspend fun downloadWebDav(url: String, username: String, password: String, includeSettings: Boolean) =
        withContext(Dispatchers.IO) {
            val temp = File.createTempFile("webdav-", ".zip", app.cacheDir)
            val connection = open(url, username, password, "GET")
            try {
                checkResponse(connection)
                connection.inputStream.use { input -> temp.outputStream().use { input.copyTo(it) } }
                restore(temp, includeSettings)
            } finally {
                connection.disconnect()
                temp.delete()
            }
        }

    private fun open(value: String, username: String, password: String, method: String): HttpURLConnection {
        val url = URL(value)
        require(url.protocol == "http" || url.protocol == "https")
        return (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 30_000
            useCaches = false
            instanceFollowRedirects = false
            if (username.isNotBlank()) {
                val credentials = Base64.getEncoder().encodeToString("$username:$password".encodeToByteArray())
                setRequestProperty("Authorization", "Basic $credentials")
            }
        }
    }

    private fun checkResponse(connection: HttpURLConnection) {
        if (connection.responseCode !in 200..299) throw IOException("WebDAV · HTTP ${connection.responseCode}")
    }

    private companion object {
        val lock = Mutex()
        val remoteName = Regex("moonveil-[0-9]+\\.zip")
    }
}
