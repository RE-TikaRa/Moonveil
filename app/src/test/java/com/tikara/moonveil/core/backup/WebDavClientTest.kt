package com.tikara.moonveil.core.backup

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebDavClientTest {
    @get:Rule val temp = TemporaryFolder()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val url = "http://127.0.0.1:${server.address.port}/archive/"
    private val client = WebDavClient(url, "", "")
    private val files = ConcurrentHashMap<String, ByteArray>()
    private val conditions = CopyOnWriteArrayList<String>()
    private val index = "/archive/moonveil-index.json"
    @Volatile private var etag: String? = null
    @Volatile private var conflict = false

    @Before
    fun start() {
        server.createContext("/") { request ->
            val path = request.requestURI.path
            val bytes = files[path]
            when {
                path == "/redirect" -> {
                    request.responseHeaders.set("Location", "/archive/unrelated.zip")
                    request.sendResponseHeaders(302, -1)
                }
                path == "/denied" -> request.sendResponseHeaders(401, -1)
                request.requestMethod == "PUT" -> {
                    val body = request.requestBody.use { it.readBytes() }
                    val match = request.requestHeaders.getFirst("If-Match")
                    val create = request.requestHeaders.getFirst("If-None-Match")
                    conditions.add("$path $match $create")
                    if ((create == "*" && bytes != null) || (path == index && conflict)) {
                        request.sendResponseHeaders(412, -1)
                    } else {
                        files[path] = body
                        request.sendResponseHeaders(201, -1)
                    }
                }
                bytes == null -> request.sendResponseHeaders(404, -1)
                else -> {
                    etag?.let { request.responseHeaders.set("ETag", it) }
                    request.sendResponseHeaders(200, bytes.size.toLong())
                    request.responseBody.use { it.write(bytes) }
                }
            }
            request.close()
        }
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    @Test
    fun historyUsesConditionalCreationAndTheObservedEntityTag() {
        val first = temp.newFile("moonveil-1.zip").apply { writeBytes(byteArrayOf(0, 1, 2)) }
        val second = temp.newFile("moonveil-2.zip").apply { writeBytes(byteArrayOf(3, 4)) }
        assertTrue(client.history().isEmpty())
        assertEquals(listOf(first.name), client.upload(first))
        etag = "\"abc\""
        assertEquals(listOf(second.name, first.name), client.upload(second))
        assertEquals(listOf(second.name, first.name), client.history())
        assertEquals(listOf("/archive/${first.name} null *", "$index null *",
            "/archive/${second.name} null *", "$index \"abc\" null"), conditions)
        val saved = temp.newFile()
        WebDavClient(url + first.name, "", "").download(saved)
        assertArrayEquals(first.readBytes(), saved.readBytes())
        conflict = true
        val failure = runCatching { client.upload(temp.newFile("moonveil-3.zip")) }.exceptionOrNull()
        assertTrue(failure?.message.orEmpty().contains("412"))
        assertEquals(listOf(second.name, first.name), client.history())
    }

    @Test
    fun anExistingEmptyIndexIsDifferentFromAMissingIndex() {
        files[index] = "[]".encodeToByteArray()
        val backup = temp.newFile("moonveil-42.zip")
        assertEquals(listOf(backup.name), client.upload(backup))
        assertEquals("$index null null", conditions.last())
        for (invalid in listOf("""["../other.zip"]""", """["moonveil-1.zip","moonveil-1.zip"]""")) {
            files[index] = invalid.encodeToByteArray()
            assertTrue(runCatching { client.history() }.isFailure)
        }
    }

    @Test
    fun singleFileUploadsSkipTheIndexAndDownloadsRejectRedirects() {
        val backup = temp.newFile("single.zip").apply { writeText("test") }
        val single = WebDavClient(url + "single.zip", "", "")
        assertTrue(single.upload(backup).isEmpty())
        assertFalse(files.containsKey(index))
        val target = temp.newFile()
        single.download(target)
        assertEquals("test", target.readText())
        for ((path, code) in listOf("redirect" to 302, "denied" to 401, "missing" to 404)) {
            val remote = WebDavClient(url.substringBefore("/archive") + "/$path", "", "")
            val failure = runCatching { remote.download(target) }.exceptionOrNull()
            assertTrue(failure?.message.orEmpty().contains(code.toString()))
            assertEquals("test", target.readText())
        }
    }
}
