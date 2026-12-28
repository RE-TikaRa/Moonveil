package com.tikara.moonveil.core

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tikara.moonveil.core.access.ControlAccess
import com.tikara.moonveil.core.clash.NativeCore
import com.tikara.moonveil.core.clash.MihomoControllerClient
import com.tikara.moonveil.core.config.Age
import com.tikara.moonveil.core.config.ConfigCodec
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigDocumentEntity
import com.tikara.moonveil.core.config.ConfigLibrary
import com.tikara.moonveil.core.config.ConfigRevisionEntity
import com.tikara.moonveil.core.config.DnsDefinition
import com.tikara.moonveil.core.config.DnsServer
import com.tikara.moonveil.core.config.MoonveilDatabase
import com.tikara.moonveil.core.config.MoonveilDatabaseProvider
import com.tikara.moonveil.core.config.PendingPreferences
import com.tikara.moonveil.core.config.ScriptDefinition
import com.tikara.moonveil.core.config.ScriptStage
import com.tikara.moonveil.core.diagnostics.startupHealth
import com.tikara.moonveil.core.engine.MihomoRuntime
import com.tikara.moonveil.core.generator.CoreGeneratorFactory
import com.tikara.moonveil.core.generator.GenerationContext
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.pipeline.NativeConfigValidator
import com.tikara.moonveil.core.pipeline.QuickJsScriptEngine
import com.tikara.moonveil.core.pipeline.ScriptExecutionContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.TimeZone
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun launcherPublishesControlsAndPageShortcuts() {
        val manager = app.getSystemService(android.content.pm.ShortcutManager::class.java)
        val shortcuts = manager.manifestShortcuts.associateBy { it.id }
        val actions = mapOf("toggle" to "TOGGLE_VPN", "start" to "START_VPN", "stop" to "STOP_VPN",
            "proxy" to "PROXY", "subscriptions" to "SUBSCRIPTIONS", "connections" to "CONNECTIONS")
        for ((id, action) in actions.entries.take(manager.maxShortcutCountPerActivity)) {
            val intent = requireNotNull(shortcuts.getValue(id).intent)
            assertEquals("${app.packageName}.action.$action", intent.action)
            assertEquals("${app.packageName}.MainActivity", intent.component?.className)
        }
    }

    @Test
    fun controlGrantsRequireTheInstalledCallerAndCurrentSignatures() = runBlocking {
        val caller = InstrumentationRegistry.getInstrumentation().context.packageName
        val uid = app.packageManager.getApplicationInfo(caller, 0).uid
        val access = ControlAccess(app)
        assertNull(access.identify(null, uid))
        assertNull(access.identify(caller, app.applicationInfo.uid))
        val source = requireNotNull(access.identify(caller, uid))
        assertFalse(access.trusted(source))
        access.allow(source)
        try {
            val restored = ControlAccess(app)
            assertTrue(restored.trusted(source))
            assertFalse(restored.trusted(source.copy(packageName = app.packageName)))
            assertFalse(restored.trusted(source.copy(signatures = setOf("other"))))
        } finally {
            access.revoke(caller)
        }
        assertFalse(access.trusted(source))
    }

    @Test
    fun packagedCoresAcceptGeneratedConfigurations() = runBlocking {
        assertEquals(emptyList<String>(), app.startupHealth().missing)
        val validator = NativeConfigValidator(app)
        for (core in CoreType.entries) {
            val doc = ConfigDocument(name = "Local", targetCore = core,
                dns = DnsDefinition(servers = listOf(DnsServer(name = "Local", address = "127.0.0.1"))))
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
    fun geoFilesAreValidatedByTheEmbeddedCore() {
        val file = files.newFile()
        file.writeBytes(byteArrayOf(10, 14, 10, 2, 67, 78, 18, 8, 10, 4, 127, 0, 0, 0, 16, 8))
        assertTrue(NativeCore.verifyGeo(file.path, "geoip.dat"))
        assertTrue(!NativeCore.verifyGeo(file.path, "geosite.dat"))
        file.writeBytes(byteArrayOf(10, 11, 10, 2, 67, 78, 18, 5, 18, 3, 97, 46, 98))
        assertTrue(NativeCore.verifyGeo(file.path, "geosite.dat"))
        assertTrue(!NativeCore.verifyGeo(file.path, "geoip.dat"))
        file.writeText("invalid")
        for (kind in com.tikara.moonveil.core.resource.ResourceKind.Geo.formats) {
            assertTrue(!NativeCore.verifyGeo(file.path, kind))
        }
    }

    @Test
    fun mihomoAcceptsDnsPoliciesAndProtocolSpecificSniffing() = runBlocking {
        val generator = CoreGeneratorFactory().create(CoreType.Mihomo)
        for (strategy in listOf("true", "false")) {
            val directory = files.newFolder()
            val options = mapOf(
                "dns.enable" to strategy, "dns.nameserver" to "127.0.0.1",
                "dns.nameserver-policy" to "+.example.org=127.0.0.1", "dns.fallback-filter.geoip" to "false",
                "clash-for-android.append-system-dns" to "true", "sniffer.enable" to "true",
                "sniffer.sniff.HTTP.ports" to "80\n8080-8090", "sniffer.sniff.TLS.ports" to "443",
                "sniffer.sniff.QUIC.ports" to "443", "sniffer.sniff.QUIC.override-destination" to "false",
                "find-process-mode" to "always", "mode" to "rule", "unified-delay" to "true",
            )
            val file = generator.generate(ConfigDocument(name = "Local", targetCore = CoreType.Mihomo),
                GenerationContext(directory, mihomo = options)).mainFile
            NativeConfigValidator(app).validate(CoreType.Mihomo, file)
        }
    }

    @Test
    fun switchingASelectorOnlyDisconnectsItsOwnStreams() = runBlocking {
        val host = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 2, host).use { server ->
            val (mixed, controller) = ServerSocket(0, 1, host).use { a ->
                ServerSocket(0, 1, host).use { b -> a.localPort to b.localPort }
            }
            val config = files.newFolder().resolve("config.yaml")
            config.writeText("""
                mixed-port: $mixed
                external-controller: 127.0.0.1:$controller
                profile: {store-selected: false}
                proxy-groups:
                  - {name: Route, type: select, proxies: [DIRECT, REJECT]}
                rules: ['MATCH,Route']
            """.trimIndent())
            val runtime = MihomoRuntime(app.cacheDir)
            runtime.start(config.absolutePath)
            try {
                NativeCore.timeZone(TimeZone.getTimeZone("Asia/Kathmandu")).get()
                server.soTimeout = 5000
                Socket(host, mixed).use { client ->
                    client.soTimeout = 5000
                    client.getOutputStream().write("CONNECT 127.0.0.1:${server.localPort} HTTP/1.1\r\nHost: 127.0.0.1:${server.localPort}\r\n\r\n".encodeToByteArray())
                    val input = client.getInputStream().bufferedReader()
                    assertTrue(input.readLine().contains("200"))
                    while (!input.readLine().isNullOrEmpty()) {}
                    client.getOutputStream().write(42)
                    server.accept().use { peer ->
                        peer.soTimeout = 5000
                        assertEquals(42, peer.getInputStream().read())
                        val api = MihomoControllerClient("http://127.0.0.1:$controller", "", CoreType.Mihomo)
                        val connection = api.connections().single { "Route" in it.chains }
                        assertEquals(ZoneOffset.ofHoursMinutes(5, 45), OffsetDateTime.parse(connection.startedAt).offset)
                        api.selectProxy("Route", "REJECT")
                        assertEquals(-1, peer.getInputStream().read())
                    }
                }
            } finally {
                NativeCore.timeZone()
                runtime.stop()
            }
        }
    }

    @Test
    fun fakeIpMappingSurvivesChangingTheRuntimeDirectory() = runBlocking {
        val host = InetAddress.getByName("127.0.0.1")
        val port = ServerSocket(0, 1, host).use { it.localPort }
        suspend fun query(label: String): String {
            val request = byteArrayOf(0, 1, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, label.length.toByte()) +
                label.encodeToByteArray() + byteArrayOf(7) + "invalid".encodeToByteArray() + byteArrayOf(0, 0, 1, 0, 1)
            val connection = withTimeout(5000) {
                var socket: Socket? = null
                while (socket == null) {
                    try {
                        socket = Socket(host, port)
                    } catch (_: ConnectException) {
                        delay(50)
                    }
                }
                socket
            }
            return connection.use { client ->
                client.soTimeout = 5000
                client.getOutputStream().write(byteArrayOf(0, request.size.toByte()) + request)
                val input = DataInputStream(client.getInputStream())
                val reply = ByteArray(input.readUnsignedShort()).also(input::readFully)
                assertEquals(1, reply[7].toInt())
                requireNotNull(InetAddress.getByAddress(reply.takeLast(4).toByteArray()).hostAddress)
            }
        }
        val runtime = MihomoRuntime(app.cacheDir)
        suspend fun runSession(first: String, second: String): String {
            val config = files.newFolder().resolve("config.yaml")
            config.writeText("""
                profile: {store-fake-ip: true}
                dns:
                  enable: true
                  listen: 127.0.0.1:$port
                  enhanced-mode: fake-ip
                  nameserver: [127.0.0.1]
            """.trimIndent())
            runtime.start(config.absolutePath)
            try {
                val address = query(first)
                val other = query(second)
                assertTrue(address != other)
                assertTrue(app.cacheDir.resolve("mihomo/cache.db").isFile)
                assertFalse(config.parentFile!!.resolve("cache.db").exists())
                return if (first == "alpha") address else other
            } finally {
                runtime.stop()
            }
        }
        assertEquals(runSession("alpha", "beta"), runSession("beta", "alpha"))
    }

    @Test
    fun stoppingMihomoReleasesNamedAndMixedListeners() = runBlocking {
        val host = InetAddress.getByName("127.0.0.1")
        val (mixed, named) = ServerSocket(0, 1, host).use { a ->
            ServerSocket(0, 1, host).use { b -> a.localPort to b.localPort }
        }
        val config = files.newFolder().resolve("config.yaml")
        config.writeText("""
            mixed-port: $mixed
            listeners:
              - {name: local, type: http, listen: 127.0.0.1, port: $named}
        """.trimIndent())
        val runtime = MihomoRuntime(app.cacheDir)
        runtime.start(config.absolutePath)
        try {
            for (port in listOf(mixed, named)) Socket(host, port).use { assertTrue(it.isConnected) }
        } finally {
            runtime.stop()
        }
        for (port in listOf(mixed, named)) ServerSocket(port, 1, host).use { assertTrue(it.isBound) }
    }

    @Test
    fun ageKeyHelperHandlesBothFormatsAndRejectsInvalidInput() {
        val pairs = listOf(false, true).map { Age.generateKeyPair(it) }
        for ((identity, recipient) in pairs) {
            assertEquals(recipient, Age.publicKeys(identity))
            assertTrue(Age.validRecipients(recipient))
            val cipher = Age.encrypt("test".encodeToByteArray(), recipient.encodeToByteArray())
            assertEquals("test", Age.decrypt(cipher, identity.encodeToByteArray()))
        }
        assertEquals(pairs.joinToString("\n") { it.second }, Age.publicKeys(pairs.joinToString("\n") { it.first }))
        assertTrue(Age.publicKeys("invalid") == null)
        assertTrue(!Age.validRecipients("invalid"))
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
    fun openingTheOriginalDatabaseKeepsItsDocumentAndHistory() = runBlocking {
        val file = files.newFolder().resolve("profiles.db")
        val doc = ConfigDocument(name = "旧订阅", targetCore = CoreType.Mihomo, revision = 1)
        val payload = JSONObject(ConfigCodec.encode(doc)).apply {
            put("schemaVersion", 1)
            remove("merges")
            remove("acknowledgedCapabilities")
        }.toString()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("""CREATE TABLE config_documents (
                id TEXT NOT NULL PRIMARY KEY, schemaVersion INTEGER NOT NULL, revision INTEGER NOT NULL,
                name TEXT NOT NULL, targetCore TEXT NOT NULL, payloadJson TEXT NOT NULL, updatedAt INTEGER NOT NULL
            )""")
            db.execSQL("""CREATE TABLE config_revisions (
                documentId TEXT NOT NULL, revision INTEGER NOT NULL, payloadJson TEXT NOT NULL, source TEXT NOT NULL,
                createdAt INTEGER NOT NULL, PRIMARY KEY(documentId, revision)
            )""")
            db.execSQL("INSERT INTO config_documents VALUES (?, 1, 1, ?, ?, ?, 1)",
                arrayOf(doc.id, doc.name, doc.targetCore.name, payload))
            db.execSQL("INSERT INTO config_revisions VALUES (?, 1, ?, 'profile', 1)", arrayOf(doc.id, payload))
            db.version = 1
        }
        val database = MoonveilDatabaseProvider.open(app, file.absolutePath)
        try {
            val dao = database.configDocumentDao()
            val library = ConfigLibrary.read(dao.observeDocuments().first())
            assertEquals(doc, library.documents.single())
            assertTrue(library.unreadable.isEmpty())
            assertEquals(payload, dao.findRevision(doc.id, 1)?.payloadJson)
            val backup = database.backupDao()
            assertTrue(backup.snapshots().isEmpty())
            assertTrue(backup.resources().isEmpty())
            assertTrue(backup.resourceRevisions().isEmpty())
            assertNull(backup.pendingPreferences())
            val preferences = PendingPreferences(payload = """{"settings_theme":"dark"}""")
            backup.stagePreferences(preferences)
            assertEquals(preferences, backup.pendingPreferences())
            backup.finishRestore()
            assertNull(backup.pendingPreferences())
        } finally {
            database.close()
        }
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
