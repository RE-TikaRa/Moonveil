package com.tikara.moonveil.core.profile

import android.content.Context
import androidx.core.net.toUri
import com.tikara.moonveil.core.model.Profile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ProfileRepository(
    private val context: Context,
    private val store: ProfileStore = ProfileStore(context.moonveilDataStore),
) {
    val profiles: Flow<List<Profile>> = store.profiles

    suspend fun save(profile: Profile) {
        store.save(profile)
    }

    suspend fun delete(profile: Profile) {
        store.delete(profile.id)
        profile.contentFile?.let { File(context.filesDir, it).delete() }
    }

    suspend fun update(profile: Profile): Profile = withContext(Dispatchers.IO) {
        val contentFile = profile.contentFile ?: "profiles/${profile.id}.yaml"
        val destination = File(context.filesDir, contentFile)
        destination.parentFile?.mkdirs()
        val temporary = File(context.cacheDir, "${profile.id}.yaml.tmp")

        openSource(profile.source).use { input ->
            temporary.outputStream().use { output ->
                input.copyTo(output)
            }
        }

        Files.move(
            temporary.toPath(),
            destination.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
        )

        profile.copy(contentFile = contentFile).also { store.save(it) }
    }

    suspend fun readContent(profile: Profile): String = withContext(Dispatchers.IO) {
        val contentFile = profile.contentFile ?: throw IOException("Profile has not been downloaded")
        File(context.filesDir, contentFile).readText()
    }

    suspend fun writeContent(profile: Profile, content: String) = withContext(Dispatchers.IO) {
        val contentFile = profile.contentFile ?: throw IOException("Profile has not been downloaded")
        val destination = File(context.filesDir, contentFile)
        val temporary = File(context.cacheDir, "${profile.id}.yaml.tmp")
        temporary.writeText(content)
        Files.move(
            temporary.toPath(),
            destination.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
        )
    }

    suspend fun createBackup(): File = withContext(Dispatchers.IO) {
        val directory = File(context.filesDir, "backups").apply { mkdirs() }
        val backup = File(directory, "moonveil-${System.currentTimeMillis()}.zip")
        ZipOutputStream(backup.outputStream().buffered()).use { archive ->
            val root = context.filesDir
            root.walkTopDown()
                .filter { it.isFile && !it.startsWith(directory) }
                .forEach { file ->
                    val relative = file.relativeTo(root).invariantSeparatorsPath
                    archive.putNextEntry(ZipEntry(relative))
                    file.inputStream().use { input -> input.copyTo(archive) }
                    archive.closeEntry()
                }
        }
        backup
    }

    private fun openSource(source: Profile.Source) = when (source) {
        is Profile.Source.File -> openFile(source.path)
        is Profile.Source.Url -> openUrl(source.value)
    }

    private fun openFile(value: String) = if (value.startsWith("content://")) {
        context.contentResolver.openInputStream(value.toUri())
            ?: throw IOException("Unable to open profile content")
    } else {
        File(value).inputStream()
    }

    private fun openUrl(value: String) = URL(value).let { url ->
        require(url.protocol == "http" || url.protocol == "https")
        (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "text/yaml, text/plain, application/octet-stream")
            if (responseCode !in 200..299) {
                disconnect()
                throw IOException("Profile download failed with HTTP $responseCode")
            }
        }.inputStream
    }
}
