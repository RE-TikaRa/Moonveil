package com.tikara.moonveil.core

import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.test.platform.app.InstrumentationRegistry
import com.tikara.moonveil.core.clash.clash
import com.tikara.moonveil.core.config.Age
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigRepository
import com.tikara.moonveil.core.config.ConfigSource
import com.tikara.moonveil.core.config.parseNativeConfig
import com.tikara.moonveil.core.engine.MihomoRuntime
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.pipeline.ConfigGenerationPipeline
import com.tikara.moonveil.core.profile.ProfileRepository
import com.tikara.moonveil.core.runtime.StartRequest
import com.tikara.moonveil.ui.profile.decodeCode
import com.tikara.moonveil.ui.profile.decodeFrame
import com.tikara.moonveil.ui.profile.subscription
import com.tikara.moonveil.ui.profile.subscriptionCode
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
    fun systemDocumentsCommitExternalEditsAndKeepRemoteSourcesReadOnly() = runBlocking(Dispatchers.IO) {
        val original = "rules: ['MATCH,DIRECT']"
        val local = configs.saveNative(ConfigDocument(name = "External", targetCore = CoreType.Mihomo), original, "import")
        val authority = "${app.packageName}.files"
        val resolver = app.contentResolver
        fun uri(name: String) = DocumentsContract.buildDocumentUri(authority, "profiles/${local.id}/$name")
        fun read(file: Uri) = requireNotNull(resolver.openInputStream(file)).bufferedReader().use { it.readText() }
        try {
            val attached = configs.putFile(local, "rules/local.yaml", "payload: []".encodeToByteArray())
            val main = uri("config.yaml")
            val children = DocumentsContract.buildChildDocumentsUri(authority, "profiles/${local.id}")
            val names = requireNotNull(resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null)).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) } }
            assertEquals(setOf("rules", "config.yaml"), names)
            assertEquals(original, read(main))
            val edited = "rules: ['MATCH,REJECT']"
            requireNotNull(resolver.openOutputStream(main, "wt")).use { it.write(edited.encodeToByteArray()) }
            val latest = withTimeout(15000) {
                configs.library.first { it.documents.any { doc -> doc.id == local.id && doc.revision > attached.revision } }
            }.documents.single { it.id == local.id }
            assertEquals(edited, configs.raw(latest))
            assertEquals(original, configs.raw(local))
            val moved = requireNotNull(DocumentsContract.renameDocument(resolver, uri("rules/local.yaml"), "renamed.yaml"))
            assertEquals("payload: []", read(moved))
            assertTrue(DocumentsContract.deleteDocument(resolver, moved))
            val saved = requireNotNull(configs.find(local.id))
            assertTrue(saved.files.isEmpty())
            val first = configs.putFile(saved, "rules/a.yaml", byteArrayOf(1))
            val second = configs.putFile(first, "rules/deep/b.yaml", byteArrayOf(2))
            val sibling = configs.putFile(second, "rules2/c.yaml", byteArrayOf(3))
            assertTrue(runCatching { configs.changePath(sibling, "rules", "rules2") }.isFailure)
            assertTrue(runCatching { configs.changePath(sibling, "rules", "rules/deep") }.isFailure)
            val directory = requireNotNull(DocumentsContract.renameDocument(resolver, uri("rules"), "renamed"))
            val renamed = requireNotNull(configs.find(local.id))
            assertEquals(sibling.revision + 1, renamed.revision)
            assertEquals(sibling.files["rules/deep/b.yaml"], renamed.files["renamed/deep/b.yaml"])
            assertTrue(DocumentsContract.deleteDocument(resolver, directory))
            val removed = requireNotNull(configs.find(local.id))
            assertEquals(renamed.revision + 1, removed.revision)
            assertEquals(setOf("rules2/c.yaml"), removed.files.keys)
            val restored = configs.restore(local.id, removed.revision, sibling.revision)
            assertEquals(sibling.files, restored.files)
            configs.save(restored.copy(source = ConfigSource("https://example.org/config")))
            assertTrue(runCatching { resolver.openOutputStream(main, "wt")?.close() }.isFailure)
            assertEquals(edited, read(main))
        } finally {
            configs.delete(local.id)
        }
    }

    @Test
    fun changingSubscriptionSourceValidatesBeforeReplacingTheCurrentVersion() = runBlocking(Dispatchers.IO) {
        val first = files.newFile().apply { writeText("rules: ['MATCH,DIRECT']") }
        val second = files.newFile().apply { writeText("rules: ['MATCH,Missing']") }
        val initial = ConfigDocument(name = "Source", targetCore = CoreType.Mihomo, source = ConfigSource(first.path))
        try {
            subscriptions.applySource(initial)
            val saved = requireNotNull(configs.find(initial.id))
            val changed = saved.copy(source = ConfigSource(second.path))
            assertTrue(runCatching { subscriptions.applySource(changed) }.isFailure)
            assertEquals(saved, configs.find(initial.id))
            second.writeText(first.readText())
            subscriptions.applySource(changed)
            val same = requireNotNull(configs.find(initial.id))
            assertEquals(second.path, same.source?.location)
            assertEquals(saved.nativeSnapshotId, same.nativeSnapshotId)
            first.writeText("rules: ['MATCH,REJECT']")
            subscriptions.applySource(same.copy(source = ConfigSource(first.path)))
            val updated = requireNotNull(configs.find(initial.id))
            assertEquals(first.path, updated.source?.location)
            assertEquals(first.readText(), configs.raw(updated))
            assertEquals(second.readText(), configs.raw(saved))
        } finally {
            subscriptions.delete(initial)
        }
    }

    @Test
    fun encryptedSubscriptionsUpdateUsageWithoutReplacingIdenticalContent() = runBlocking(Dispatchers.IO) {
        val (identity, recipient) = Age.generateKeyPair(false)
        val key = files.newFile().apply { writeText(identity) }
        val raw = "rules: ['MATCH,DIRECT']"
        val data = Age.encrypt(raw.encodeToByteArray(), recipient.encodeToByteArray())
        ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
            val source = ConfigSource("http://127.0.0.1:${server.localPort}", identity = Uri.fromFile(key).toString())
            val initial = subscriptions.save(ConfigDocument(name = "Encrypted", targetCore = CoreType.Mihomo, source = source))
            val response = launch {
                server.soTimeout = 30000
                for (used in listOf(100, 200)) server.accept().use { client ->
                    val reader = client.getInputStream().bufferedReader()
                    while (!reader.readLine().isNullOrEmpty()) {}
                    val header = "HTTP/1.1 200 OK\r\nContent-Length: ${data.size}\r\nConnection: close\r\n" +
                        "Subscription-Userinfo: upload=10; download=$used; total=500; expire=2000000000\r\n" +
                        "Profile-Update-Interval: 2\r\n\r\n"
                    client.getOutputStream().apply { write(header.encodeToByteArray()); write(data) }
                }
            }
            try {
                subscriptions.update(initial)
                val saved = requireNotNull(configs.find(initial.id))
                assertEquals(raw, configs.raw(saved))
                assertEquals(100L, saved.source?.download)
                assertEquals(120L, saved.source?.intervalMinutes)
                val manual = subscriptions.save(saved.copy(source = requireNotNull(saved.source).copy(intervalMinutes = 0)))
                subscriptions.update(manual)
                val refreshed = requireNotNull(configs.find(initial.id))
                assertEquals(saved.nativeSnapshotId, refreshed.nativeSnapshotId)
                assertEquals(0L, refreshed.source?.intervalMinutes)
                assertEquals(200L, refreshed.source?.download)
                assertEquals(2000000000000L, refreshed.source?.expiresAt)
            } finally {
                server.close()
                response.cancel()
                subscriptions.delete(initial)
            }
        }
    }

    @Test
    fun subscriptionImagesAndExternalSourcesKeepTheOriginalUrl() {
        val url = "https://example.org/config?x=a+b&v=a%26b"
        val matrix = subscriptionCode("组 A", url, "sing-box")
        val stride = matrix.width + 16
        val frame = ByteArray(stride * matrix.height) { -1 }
        for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
            if (matrix[x, y]) frame[y * stride + x] = 0
        }
        val scanned = requireNotNull(decodeFrame(frame, matrix.width, matrix.height, stride))
        assertEquals(url, scanned.toUri().subscription()?.source?.location)
        frame.fill(0)
        assertTrue(decodeFrame(frame, matrix.width, matrix.height, stride) == null)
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
        val link = "clashmeta://install-config?url=https://example.org/feed&update-interval="
        assertEquals(30L, (link + "30").toUri().subscription()?.source?.intervalMinutes)
        assertTrue((link + "0").toUri().subscription()?.source?.useServerInterval == false)
        assertTrue((link + "-1").toUri().subscription() == null)
        val fileRequest = "clash://install-config?type=file&url=content://example.org/profile".toUri().subscription()
        assertEquals("", fileRequest?.source?.location)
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
    fun desktopRoutingSettingsStayInTheSourceProfile() = runBlocking(Dispatchers.IO) {
        val source = """
            interface-name: eth0
            routing-mark: 42
            listeners:
              - {type: tun, name: desktop}
              - {type: redir, name: redirect, port: 7892}
              - {type: tproxy, name: transparent, port: 7893}
            rules: ['MATCH,DIRECT']
        """.trimIndent()
        val document = configs.saveNative(ConfigDocument(name = "Desktop", targetCore = CoreType.Mihomo), source, "import")
        val pipeline = ConfigGenerationPipeline(app)
        try {
            val session = pipeline.generate(StartRequest(document.id, false), emptyMap())
            val runtime = MihomoRuntime(app.cacheDir)
            try {
                runtime.start(session.configurationPath)
                assertEquals(7890, session.localProxies.single().port)
                assertTrue(session.clash().version().isNotBlank())
                assertEquals(source, configs.raw(document))
            } finally {
                runtime.stop()
                pipeline.release(session)
            }
        } finally {
            configs.delete(document.id)
        }
    }

    @Test
    fun groupChecksUseTheProfileUrlAndExpectedStatus() = runBlocking(Dispatchers.IO) {
        val host = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 4, host).use { server ->
            val source = files.newFile()
            val endpoint = "http://example.invalid/health"
            source.writeText("""
                proxies:
                  - {type: http, name: Node, server: 127.0.0.1, port: ${server.localPort}}
                proxy-groups:
                  - {name: Group, type: select, proxies: [Node], url: $endpoint, expected-status: 204}
                  - {name: Strict, type: select, proxies: [Node], url: $endpoint, expected-status: 200}
                  - {name: Short, type: select, proxies: [Node], url: $endpoint, timeout: 500}
                rules: ['MATCH,Group']
            """.trimIndent())
            val document = requireNotNull(configs.import(Uri.fromFile(source), CoreType.Mihomo))
            val pipeline = ConfigGenerationPipeline(app)
            val session = pipeline.generate(StartRequest(document.id, false), emptyMap())
            val runtime = MihomoRuntime(app.cacheDir)
            try {
                runtime.start(session.configurationPath)
                val controller = session.clash()
                val groups = controller.proxyGroups().associateBy { it.name }
                val group = groups.getValue("Group")
                assertEquals(endpoint, group.testUrl)
                assertEquals("204", group.expectedStatus)
                server.soTimeout = 10000
                val response = launch {
                    repeat(3) { index ->
                        server.accept().use { client ->
                            client.soTimeout = 5000
                            val reader = client.getInputStream().bufferedReader()
                            val request = reader.readLine()
                            assertTrue(request.startsWith("CONNECT example.invalid:80"))
                            while (!reader.readLine().isNullOrEmpty()) {}
                            client.getOutputStream().write("HTTP/1.1 200 OK\r\n\r\n".encodeToByteArray())
                            assertTrue(reader.readLine().startsWith("HEAD /health "))
                            while (!reader.readLine().isNullOrEmpty()) {}
                            if (index == 2) {
                                client.soTimeout = 3000
                                assertEquals(-1, reader.read())
                            } else client.getOutputStream().write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".encodeToByteArray())
                        }
                    }
                }
                assertTrue(controller.checkGroup(group).getValue("Node") > 0)
                assertEquals(-1L, controller.checkGroup(groups.getValue("Strict")).getValue("Node"))
                assertEquals(-1L, controller.checkGroup(groups.getValue("Short")).getValue("Node"))
                response.join()
            } finally {
                runtime.stop()
                pipeline.release(session)
                configs.delete(document.id)
            }
        }
    }

    @Test
    fun mixedGroupsCheckEachProviderAndTheCurrentNestedExit() = runBlocking(Dispatchers.IO) {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            val raw = """
                proxies:
                  - {type: http, name: Node, server: 127.0.0.1, port: ${server.localPort}}
                proxy-providers:
                  first:
                    type: inline
                    payload: [{type: http, name: One, server: 127.0.0.1, port: ${server.localPort}}]
                    health-check: {enable: false, url: http://example.invalid/first, expected-status: 204}
                  second:
                    type: inline
                    payload: [{type: http, name: Two, server: 127.0.0.1, port: ${server.localPort}}]
                    health-check: {enable: false, url: http://example.invalid/second, expected-status: 200}
                proxy-groups:
                  - {name: Nested, type: select, proxies: [Node]}
                  - {name: Mixed, type: select, proxies: [Nested], use: [first, second]}
                  - {name: All, type: select, include-all: true, url: http://example.invalid/all, expected-status: 204}
                rules: ['MATCH,Mixed']
            """.trimIndent()
            val document = configs.saveNative(ConfigDocument(name = "Mixed", targetCore = CoreType.Mihomo), raw, "import")
            val pipeline = ConfigGenerationPipeline(app)
            val session = pipeline.generate(StartRequest(document.id, false), emptyMap())
            val runtime = MihomoRuntime(app.cacheDir)
            try {
                runtime.start(session.configurationPath)
                val controller = session.clash()
                val groups = controller.proxyGroups().associateBy { it.name }
                val mixed = groups.getValue("Mixed")
                assertEquals(listOf("Nested", "One", "Two"), mixed.groupTargets)
                assertEquals(listOf("Node", "One", "Two"), mixed.testable)
                server.soTimeout = 10000
                val response = launch {
                    repeat(6) {
                        server.accept().use { client ->
                            client.soTimeout = 5000
                            val input = client.getInputStream().bufferedReader()
                            while (!input.readLine().isNullOrEmpty()) {}
                            client.getOutputStream().write("HTTP/1.1 200 OK\r\n\r\n".encodeToByteArray())
                            assertTrue(input.readLine().startsWith("HEAD /"))
                            while (!input.readLine().isNullOrEmpty()) {}
                            client.getOutputStream().write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".encodeToByteArray())
                        }
                    }
                }
                val results = controller.checkGroup(mixed)
                assertTrue(results.getValue("Nested") > 0)
                assertTrue(results.getValue("One") > 0)
                assertEquals(-1L, results.getValue("Two"))
                val all = controller.checkGroup(groups.getValue("All"))
                assertEquals(setOf("Node", "One", "Two"), all.keys)
                assertTrue(all.values.all { it > 0 })
                assertEquals(-1L, controller.proxyGroups().single { it.name == "Mixed" }.delays["Two"])
                response.join()
            } finally {
                runtime.stop()
                pipeline.release(session)
                configs.delete(document.id)
            }
        }
    }

    @Test
    fun freshProfilesLoadGeoAndBundledRulesWithoutDownloads() = runBlocking(Dispatchers.IO) {
        val pipeline = ConfigGenerationPipeline(app)
        for (dat in listOf(false, true)) {
            val raw = """
                geodata-mode: $dat
                geox-url: {geoip: &offline 'http://127.0.0.1:1/', mmdb: *offline, asn: *offline, geosite: *offline}
                rule-providers:
                  local: {type: http, url: *offline, format: mrs, behavior: domain, path-in-bundle: geo/geosite/cn.mrs}
                rules: ['RULE-SET,local,REJECT', 'GEOSITE,cn,DIRECT', 'GEOIP,CN,DIRECT', 'IP-ASN,13335,DIRECT', 'MATCH,DIRECT']
            """.trimIndent()
            val document = configs.saveNative(ConfigDocument(name = "Geo", targetCore = CoreType.Mihomo), raw, "import")
            try {
                pipeline.validateNative(document, raw)
                val session = pipeline.generate(StartRequest(document.id, false), emptyMap())
                val runtime = MihomoRuntime(app.cacheDir)
                try {
                    val directory = File(session.configurationPath).parentFile
                    for (file in listOf(if (dat) "geoip.dat" else "geoip.metadb", "ASN.mmdb", "geosite.dat", "BundleMRS.7z")) {
                        assertTrue(file, File(directory, file).length() > 0)
                    }
                    runtime.start(session.configurationPath)
                    assertTrue(session.clash().providers().any { it.name == "local" && it.type == "rules" })
                    assertTrue(configs.providerDirectory(document.id).listFiles().orEmpty().single().length() > 0)
                    assertEquals(raw, configs.raw(document))
                } finally {
                    runtime.stop()
                    pipeline.release(session)
                }
            } finally {
                configs.delete(document.id)
            }
        }
    }

    @Test
    fun remoteProvidersSurviveAnOfflineStartAndReload() = runBlocking(Dispatchers.IO) {
        val source = files.newFile()
        val (identity, recipient) = Age.generateKeyPair(false)
        val key = files.newFile().apply { writeText(identity) }
        val proxies = "proxies: [{name: Local, type: http, server: 127.0.0.1, port: 8888}]"
        val encrypted = Age.encrypt(proxies.encodeToByteArray(), recipient.encodeToByteArray())
        val armor = Base64.getEncoder().encodeToString(encrypted).chunked(64).joinToString("\n")
        val initial = subscriptions.save(ConfigDocument(name = "Offline providers", targetCore = CoreType.Mihomo,
            source = ConfigSource(source.path, identity = Uri.fromFile(key).toString())))
        val pipeline = ConfigGenerationPipeline(app)
        val cache = configs.providerDirectory(initial.id)
        try {
            ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
                val url = "http://127.0.0.1:${server.localPort}"
                source.writeText("""
                    proxy-providers:
                      local: {type: http, url: $url/proxies, path: ./sources/nodes.yaml, header: {X-Test: [offline]}}
                    rule-providers:
                      local: {type: http, url: $url/rules, behavior: domain}
                    proxy-groups:
                      - {name: Select, type: select, use: [local]}
                    rules: ['RULE-SET,local,REJECT', 'MATCH,Select']
                """.trimIndent())
                val response = launch {
                    server.soTimeout = 15000
                    repeat(2) {
                        server.accept().use { client ->
                            val input = client.getInputStream().bufferedReader()
                            val request = input.readLine()
                            val headers = generateSequence(input::readLine).takeWhile { it.isNotEmpty() }.toList()
                            val data = if (request.contains("/proxies")) {
                                assertTrue(headers.any { it.equals("X-Test: offline", true) })
                                "-----BEGIN AGE ENCRYPTED FILE-----\n$armor\n-----END AGE ENCRYPTED FILE-----\n"
                            } else "payload: ['example.org']"
                            val header = "HTTP/1.1 200 OK\r\nContent-Length: ${data.length}\r\nConnection: close\r\n\r\n"
                            client.getOutputStream().write((header + data).encodeToByteArray())
                        }
                    }
                }
                subscriptions.update(initial)
                response.join()
            }
            assertEquals(2, cache.listFiles()?.size)
            val saved = requireNotNull(configs.find(initial.id))
            val downloads = configs.cachedFiles(saved)
            assertEquals(setOf("sources/nodes.yaml", "providers/rules/local.yaml"), downloads.keys)
            val resolver = app.contentResolver
            fun uri(path: String) = DocumentsContract.buildDocumentUri("${app.packageName}.files", "profiles/${initial.id}/$path")
            val nodes = requireNotNull(resolver.openInputStream(uri("sources/nodes.yaml"))).bufferedReader().use { it.readText() }
            assertTrue(nodes.contains(armor))
            val rules = "providers/rules/local.yaml"
            assertEquals("payload: ['example.org']", downloads.getValue(rules).readText())
            requireNotNull(resolver.openOutputStream(uri(rules), "wt")).use { it.write("payload: ['example.net']".encodeToByteArray()) }
            val edited = withTimeout(15000) {
                configs.library.first { it.documents.any { doc -> doc.id == saved.id && rules in doc.files } }
            }.documents.single { it.id == saved.id }
            assertEquals("payload: ['example.net']", configs.profileFile(edited, rules).readText())
            assertEquals("payload: ['example.org']", downloads.getValue(rules).readText())
            assertEquals(setOf("sources/nodes.yaml"), configs.cachedFiles(edited).keys)
            repeat(2) {
                val session = pipeline.generate(StartRequest(initial.id, false), emptyMap())
                val runtime = MihomoRuntime(app.cacheDir, providerIdentity = session.providerIdentity)
                try {
                    assertTrue(!File(session.configurationPath).readText().contains(identity))
                    runtime.start(session.configurationPath)
                    val controller = session.clash()
                    val group = controller.proxyGroups().single { it.name == "Select" }
                    assertEquals(listOf("Local"), group.proxies)
                    assertEquals(listOf("Local"), group.testable)
                    assertEquals("local", group.providers["Local"])
                    val providers = controller.providers().filter { it.name == "local" }
                    assertEquals(setOf("proxies", "rules"), providers.map { it.type }.toSet())
                    assertTrue(providers.all { (it.updatedAt?.epochSecond ?: 0) > 0 })
                } finally {
                    runtime.stop()
                    pipeline.release(session)
                }
            }
            assertTrue(cache.listFiles().orEmpty().all { !it.readText().contains(proxies) })
            assertEquals(source.readText(), configs.raw(requireNotNull(configs.find(initial.id))))
        } finally {
            subscriptions.delete(initial)
        }
        assertTrue(!cache.exists())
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
