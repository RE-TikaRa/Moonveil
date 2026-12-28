package com.tikara.moonveil.core

import android.graphics.Bitmap
import android.net.Uri
import androidx.core.net.toUri
import androidx.test.platform.app.InstrumentationRegistry
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigRepository
import com.tikara.moonveil.core.config.ConfigSource
import com.tikara.moonveil.core.config.parseNativeConfig
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.pipeline.ConfigGenerationPipeline
import com.tikara.moonveil.core.profile.ProfileRepository
import com.tikara.moonveil.core.runtime.StartRequest
import com.tikara.moonveil.ui.profile.decodeCode
import com.tikara.moonveil.ui.profile.subscription
import com.tikara.moonveil.ui.profile.subscriptionCode
import java.io.File
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SubscriptionIntegrationTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val subscriptions = ProfileRepository(app)
    private val configs = ConfigRepository(app)
    @get:Rule val files = TemporaryFolder(app.cacheDir)

    @Test
    fun subscriptionImagesAndExternalSourcesKeepTheOriginalUrl() {
        val url = "https://example.org/config?x=a+b&v=a%26b"
        val matrix = subscriptionCode("组 A", url, "sing-box")
        val pixels = IntArray(matrix.width * matrix.height) {
            if (matrix[it % matrix.width, it / matrix.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
        val file = files.newFile("code.png")
        file.outputStream().use {
            Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val profile = requireNotNull(app.decodeCode(Uri.fromFile(file)))
        assertEquals("组 A", profile.name)
        assertEquals(url, profile.source?.location)
        assertEquals(CoreType.SingBox, profile.targetCore)
        assertEquals("External", url.toUri().subscription("External")?.name)
        assertTrue("file:///tmp/demo".toUri().subscription() == null)
        assertTrue("clash://install-config?src=file:///demo".toUri().subscription() == null)
        assertTrue("clash://install-config?url=https://example.org&core=bad".toUri().subscription() == null)
    }

    @Test
    fun nodeSubscriptionsPreserveTransportAndRejectPartialImports() = runBlocking(Dispatchers.IO) {
        fun encode(text: String) = Base64.getEncoder().encodeToString(text.encodeToByteArray())
        val vmess = """{"ps":"PROXY","add":"example.org","port":"443","id":"aa56bb14-7c24-41d0-9faa-195b162f5c73",
            "aid":"8","tls":"tls","net":"ws","host":"example.org","path":"/ws"}"""
        val ss = encode("aes-128-gcm:example@example.org:8443")
        val links = "vmess://${encode(vmess)}\r\nss://$ss#PROXY"
        val document = ConfigDocument(name = "Links", targetCore = CoreType.Mihomo)
        val pipeline = ConfigGenerationPipeline(app)
        for (raw in listOf(links, encode(links).chunked(80).joinToString("\n"))) {
            val root = parseNativeConfig(raw, document.targetCore)
            val nodes = root.getJSONArray("proxies")
            assertEquals(2, nodes.length())
            val first = nodes.getJSONObject(0)
            assertEquals(8, first.getInt("alterId"))
            assertTrue(first.getBoolean("tls"))
            assertEquals("/ws", first.getJSONObject("ws-opts").getString("path"))
            assertEquals("aes-128-gcm", nodes.getJSONObject(1).getString("cipher"))
            val group = root.getJSONArray("proxy-groups").getJSONObject(0)
            assertEquals("select", group.getString("type"))
            assertEquals("MATCH,${group.getString("name")}", root.getJSONArray("rules").getString(0))
            assertEquals(2, group.getJSONArray("proxies").length())
            pipeline.validateNative(document, raw)
        }
        for (bad in listOf("unknown://private", "vmess://private", "vless://private@example.org")) {
            val failure = runCatching { parseNativeConfig("$links\n$bad", document.targetCore) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException && "private" !in failure.message.orEmpty())
        }
        assertTrue(runCatching { parseNativeConfig(encode(links), CoreType.Xray) }.exceptionOrNull()?.message.orEmpty().contains("Mihomo"))
    }

    @Test
    fun associatedFilesFollowRevisionsAndCopiesIntoMihomo() = runBlocking(Dispatchers.IO) {
        val source = files.newFile()
        val name = "rules/local.yaml"
        val rules = "payload: ['example.org']"
        source.writeText("""
            rule-providers:
              local: {type: file, behavior: domain, path: ./$name}
            rules: ['RULE-SET,local,REJECT', 'MATCH,DIRECT']
        """.trimIndent())
        val initial = subscriptions.save(ConfigDocument(name = "With rules", targetCore = CoreType.Mihomo,
            source = ConfigSource(source.path)))
        val pipeline = ConfigGenerationPipeline(app)
        var copy: ConfigDocument? = null
        try {
            val attached = configs.putFile(initial, name, rules.encodeToByteArray())
            subscriptions.update(attached)
            val saved = requireNotNull(configs.find(initial.id))
            val changed = configs.putFile(saved, name, "payload: ['example.net']".encodeToByteArray())
            val restored = configs.restore(initial.id, changed.revision, saved.revision)
            val duplicate = configs.duplicate(restored)
            copy = duplicate
            assertTrue(duplicate.files.getValue(name) != saved.files.getValue(name))
            for (document in listOf(saved, duplicate)) {
                val session = pipeline.generate(StartRequest(document.id, false), emptyMap())
                try {
                    assertEquals(rules, File(File(session.configurationPath).parentFile, name).readText())
                } finally {
                    pipeline.release(session)
                }
            }
            for (path in listOf("../other", "/absolute", "config.yaml", "rules", "a//b")) {
                assertTrue(runCatching { configs.save(restored.copy(files = mapOf(path to restored.files.getValue(name)) +
                    (if (path == "rules") restored.files else emptyMap()))) }.isFailure)
            }
        } finally {
            copy?.let { configs.delete(it.id) }
            subscriptions.delete(initial)
        }
    }

    @Test
    fun changesAndRepeatedUpdatesPreserveTheLastValidSnapshot() = runBlocking(Dispatchers.IO) {
        val file = files.newFile()
        val document = subscriptions.save(ConfigDocument(name = "Local subscription", targetCore = CoreType.Mihomo,
            source = ConfigSource(file.path)))
        try {
            file.writeText("mixed-port: 17888\nrules: ['MATCH,DIRECT']")
            subscriptions.update(document)
            val saved = requireNotNull(configs.find(document.id))
            assertEquals(file.readText(), configs.raw(saved))
            subscriptions.update(saved)
            assertEquals(saved, configs.find(saved.id))
            file.writeText("{")
            assertTrue(runCatching { subscriptions.update(saved) }.isFailure)
            assertEquals(saved, configs.find(saved.id))
            val renamed = subscriptions.save(saved.copy(name = "Renamed"))
            assertEquals(renamed, subscriptions.profiles.first().single { it.id == document.id })
            assertTrue(runCatching { subscriptions.save(saved) }.isFailure)
        } finally {
            subscriptions.delete(document)
        }
    }
}
