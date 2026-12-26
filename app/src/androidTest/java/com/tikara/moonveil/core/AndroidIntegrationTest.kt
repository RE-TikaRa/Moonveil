package com.tikara.moonveil.core

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tikara.moonveil.core.config.Age
import com.tikara.moonveil.core.config.ConfigCodec
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigDocumentEntity
import com.tikara.moonveil.core.config.ConfigRevisionEntity
import com.tikara.moonveil.core.config.MoonveilDatabase
import com.tikara.moonveil.core.config.ScriptDefinition
import com.tikara.moonveil.core.config.ScriptStage
import com.tikara.moonveil.core.generator.CoreGeneratorFactory
import com.tikara.moonveil.core.generator.GenerationContext
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.pipeline.NativeConfigValidator
import com.tikara.moonveil.core.pipeline.QuickJsScriptEngine
import com.tikara.moonveil.core.pipeline.ScriptExecutionContext
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidIntegrationTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val files = TemporaryFolder(app.cacheDir)

    @Test
    fun packagedCoresAcceptGeneratedConfigurations() = runBlocking {
        val validator = NativeConfigValidator(app)
        for (core in CoreType.entries) {
            val doc = ConfigDocument(name = "Local", targetCore = core)
            val generator = CoreGeneratorFactory().create(core)
            for (tun in listOf(false, true)) {
                val directory = files.newFolder()
                val context = GenerationContext(directory, tunEnabled = tun, xrayApiAddress = directory.resolve("api.sock").path)
                val file = generator.generate(doc, context).mainFile
                validator.validate(core, file)
                val invalid = directory.resolve("invalid.${core.configExtension}").apply { writeText("{") }
                val failure = runCatching { validator.validate(core, invalid) }.exceptionOrNull()
                assertTrue(core.name, failure is IllegalArgumentException && failure.message.orEmpty().contains(core.name))
            }
        }
    }

    @Test
    fun ageUsesTheSelectedIdentityAndPreservesUnicode() {
        val identity = ByteArrayOutputStream()
        val recipient = Age.generate(identity)
        val message = """{"name":"代理组 🌙"}"""
        val encrypted = Age.encrypt(message.encodeToByteArray(), recipient.encodeToByteArray())
        val other = ByteArrayOutputStream()
        Age.generate(other)
        assertTrue(runCatching { Age.decrypt(encrypted, other.toByteArray()) }.isFailure)
        val key = identity.toByteArray()
        assertEquals(message, Age.decrypt(encrypted, key))
        assertTrue(key.all { it == 0.toByte() })
    }

    @Test
    fun quickJsUsesFreshContextsAndEnforcesScriptLimits() = runBlocking {
        val engine = QuickJsScriptEngine(timeoutMillis = 100, maxOutputBytes = 512)
        val context = ScriptExecutionContext("local", "配置 🌙", "Mihomo")
        suspend fun evaluate(source: String): JSONObject {
            val script = ScriptDefinition(name = "Local", stage = ScriptStage.Profile, source = source)
            val (json, diagnostics) = engine.transform("{}", script, context)
            assertEquals(script.id, diagnostics.scriptId)
            assertEquals(json.encodeToByteArray().size, diagnostics.outputBytes)
            return JSONObject(json)
        }
        val result = evaluate("globalThis.seen = true; config.name = context.profileName")
        assertEquals(context.profileName, result.getString("name"))
        val isolated = evaluate("return {fresh: !globalThis.seen, network: typeof fetch, file: typeof std}")
        assertTrue(isolated.getBoolean("fresh"))
        assertEquals("undefined", isolated.getString("network"))
        assertEquals("undefined", isolated.getString("file"))
        for (source in listOf("context.profileName = 'x'", "return []", "return Promise.resolve({})",
            "config.value = 'x'.repeat(513)", "while (true) {}")) {
            assertTrue(source, runCatching { evaluate(source) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(evaluate("return {ready:true}").getBoolean("ready"))
    }

    @Test
    fun rejectedRevisionRollsBackTheRoomHead() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, MoonveilDatabase::class.java).build()
        try {
            val dao = db.configDocumentDao()
            val doc = ConfigDocument(name = "Local", targetCore = CoreType.Xray, revision = 1)
            val payload = ConfigCodec.encode(doc)
            val head = ConfigDocumentEntity(doc.id, doc.schemaVersion, doc.revision, doc.name, "Xray", payload, 1)
            val revision = ConfigRevisionEntity(doc.id, doc.revision, payload, "editor", 1)
            db.withTransaction {
                dao.upsertDocument(head)
                dao.insertRevision(revision)
            }
            val rejected = runCatching {
                db.withTransaction {
                    dao.upsertDocument(head.copy(revision = 2))
                    dao.insertRevision(revision)
                }
            }
            assertTrue(rejected.isFailure)
            assertEquals(head, dao.findDocument(doc.id))
            assertEquals(revision, dao.findRevision(doc.id, 1))
            assertEquals(listOf(1L), dao.observeRevisions(doc.id).first().map { it.revision })
        } finally {
            db.close()
        }
    }
}
