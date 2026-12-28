package com.tikara.moonveil.core.backup

import com.tikara.moonveil.core.config.ConfigCodec
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigRevisionEntity
import com.tikara.moonveil.core.config.ManagedResourceEntity
import com.tikara.moonveil.core.config.ManagedResourceRevisionEntity
import com.tikara.moonveil.core.config.RawConfigSnapshotEntity
import com.tikara.moonveil.core.model.CoreType
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupArchiveTest {
    @get:Rule val temp = TemporaryFolder()

    private val raw = "mode: rule\r\nproxies: []\r\n".encodeToByteArray()
    private val hash = MessageDigest.getInstance("SHA-256").digest(raw).toHexString()
    private val document = ConfigDocument(name = "原文", targetCore = CoreType.Mihomo, revision = 1,
        nativeSnapshotId = UUID.randomUUID().toString())
    private val revisions = listOf(document.copy(revision = 2, name = "更新"), document).map {
        ConfigRevisionEntity(it.id, it.revision, ConfigCodec.encode(it), "editor", 1)
    }
    private val snapshot = RawConfigSnapshotEntity(requireNotNull(document.nativeSnapshotId), document.id,
        "Mihomo", "config.yaml", hash, "update", 1)
    private val resource = ManagedResourceEntity(UUID.randomUUID().toString(), "ProxyProvider", "代理", "yaml",
        "https://example.org/provider", 60, "{}", "provider.yaml", null, null, null, hash, 1, null, 1)
    private val version = ManagedResourceRevisionEntity(resource.id, 1, resource.localPath, hash, 1, null)
    private val archive = BackupArchive(revisions, listOf(snapshot), listOf(resource), listOf(version),
        JSONObject().put("settings_theme", "dark"))

    private fun create(): File {
        temp.newFile(snapshot.filePath).writeBytes(raw)
        temp.newFile(requireNotNull(resource.localPath)).writeBytes(raw)
        return temp.newFile("backup.zip").also { archive.write(temp.root, it) }
    }

    @Test
    fun identicalContentIsStoredOnceAndRestoredToSeparateLocations() {
        val file = create()
        ZipFile(file).use { assertEquals(3, it.size()) }
        val result = BackupArchive.read(file, temp.newFolder())
        assertEquals("更新", result.documents().single().name)
        assertEquals(revisions, result.revisions)
        assertEquals("dark", result.preferences.getString("settings_theme"))
        val original = result.snapshots.single().filePath
        val provider = requireNotNull(result.versions.single().localPath)
        assertTrue(original != provider)
        assertEquals(result.resources.single().localPath, provider)
        assertArrayEquals(raw, temp.root.resolve(original).readBytes())
        assertArrayEquals(raw, temp.root.resolve(provider).readBytes())
        assertTrue(runCatching { BackupArchive.read(file, temp.newFolder(), raw.size.toLong()) }.isFailure)
    }

    @Test
    fun associatedFilesRemainBoundToTheirProfileInBackups() {
        val attached = snapshot.copy(id = UUID.randomUUID().toString(), filePath = "list.yaml", source = "file")
        val doc = document.copy(files = mapOf("rules/list.yaml" to attached.id))
        val entry = revisions.last().copy(payloadJson = ConfigCodec.encode(doc))
        val data = archive.copy(revisions = listOf(entry), snapshots = listOf(snapshot, attached))
        assertTrue(runCatching { data.copy(snapshots = listOf(snapshot)).documents() }.isFailure)
        temp.newFile(snapshot.filePath).writeBytes(raw)
        temp.newFile(attached.filePath).writeBytes(raw)
        temp.newFile(requireNotNull(resource.localPath)).writeBytes(raw)
        val zip = temp.newFile("with-files.zip")
        data.write(temp.root, zip)
        val restored = BackupArchive.read(zip, temp.newFolder())
        val head = ConfigCodec.decode(restored.documents().single().payloadJson)
        assertEquals(doc, head)
        val file = restored.snapshots.single { it.id == head.files.getValue("rules/list.yaml") }
        assertArrayEquals(raw, temp.root.resolve(file.filePath).readBytes())
    }

    @Test
    fun invalidReferencesAndDuplicateRevisionsFailBeforeCommit() {
        for (invalid in listOf(
            archive.copy(snapshots = emptyList()),
            archive.copy(revisions = revisions + revisions.first()),
            archive.copy(resources = emptyList()),
            archive.copy(versions = listOf(version, version)),
            archive.copy(snapshots = listOf(snapshot.copy(coreType = "Xray"))),
        )) assertTrue(runCatching { invalid.documents() }.isFailure)
    }

    @Test
    fun incompleteOrInconsistentFilesAreRejectedBeforeRestore() {
        val source = create()
        for (change in listOf("missing", "library.json", "content/$hash", "unlisted")) {
            val file = temp.newFile()
            ZipOutputStream(file.outputStream()).use { output ->
                ZipFile(source).use { input ->
                    for (entry in input.entries()) {
                        if (change == "missing" && entry.name == "manifest.json") continue
                        output.putNextEntry(ZipEntry(entry.name))
                        if (entry.name == change) output.write(42)
                        else input.getInputStream(entry).use { it.copyTo(output) }
                        output.closeEntry()
                    }
                }
                if (change == "unlisted") {
                    output.putNextEntry(ZipEntry("../outside"))
                    output.write(42)
                    output.closeEntry()
                }
            }
            assertTrue(change, runCatching { BackupArchive.read(file, temp.newFolder()) }.isFailure)
            assertFalse(temp.root.resolve("outside").exists())
        }
    }
}
