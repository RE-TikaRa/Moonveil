package com.tikara.moonveil.core.backup

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupRepository(
    private val context: Context,
) {
    suspend fun createLocalBackup(): File = withContext(Dispatchers.IO) {
        val directory = File(context.filesDir, "backups").apply { mkdirs() }
        val file = File(directory, "moonveil-${System.currentTimeMillis()}.zip")
        ZipOutputStream(file.outputStream().buffered()).use { archive ->
            context.filesDir.walkTopDown()
                .filter { it.isFile && !it.startsWith(directory) }
                .forEach { source ->
                    archive.putNextEntry(ZipEntry(source.relativeTo(context.filesDir).invariantSeparatorsPath))
                    source.inputStream().use { it.copyTo(archive) }
                    archive.closeEntry()
                }
        }
        file
    }
}
