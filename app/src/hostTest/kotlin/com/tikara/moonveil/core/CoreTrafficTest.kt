package com.tikara.moonveil.core

import com.tikara.moonveil.core.clash.MihomoControllerClient
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.GeoResourceDefinition
import com.tikara.moonveil.core.config.InboundDefinition
import com.tikara.moonveil.core.config.InboundType
import com.tikara.moonveil.core.config.NodeDefinition
import com.tikara.moonveil.core.config.NodeProtocol
import com.tikara.moonveil.core.config.OutboundDefinition
import com.tikara.moonveil.core.config.RawConfigImporter
import com.tikara.moonveil.core.config.RouteAction
import com.tikara.moonveil.core.config.RouteCondition
import com.tikara.moonveil.core.config.RouteRule
import com.tikara.moonveil.core.engine.output
import com.tikara.moonveil.core.generator.CoreGeneratorFactory
import com.tikara.moonveil.core.generator.GenerationContext
import com.tikara.moonveil.core.model.CoreType
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CoreTrafficTest {
    @get:Rule val files = org.junit.rules.TemporaryFolder()

    private val visits = CopyOnWriteArrayList<Int>()
    private val loopback = "127.0.0.1"
    private fun listener() = ServerSocket(0, 1, java.net.InetAddress.getByName(loopback))

    private inner class Endpoint(val next: Endpoint? = null) : AutoCloseable {
        private val server = listener()
        val port = server.localPort
        private val worker = thread(isDaemon = true, name = "Test HTTP proxy $port") {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (error: SocketException) {
                    if (server.isClosed) break
                    throw error
                }
                socket.use(::serve)
            }
        }

        private fun serve(client: Socket) {
            client.soTimeout = 5000
            val input = client.getInputStream()
            val output = client.getOutputStream()
            val reader = input.bufferedReader()
            val connect = reader.readLine() ?: return
            check(connect.startsWith("CONNECT "))
            while (!reader.readLine().isNullOrEmpty()) {}
            visits.add(port)
            output.write("HTTP/1.1 200 Connection Established\r\n\r\n".encodeToByteArray())
            if (next != null && connect.substringBeforeLast(' ') == "CONNECT $loopback:${next.port}") {
                Socket(loopback, next.port).use { exit ->
                    exit.soTimeout = 5000
                    val upload = thread(isDaemon = true) { input.copyTo(exit.getOutputStream()) }
                    exit.getInputStream().copyTo(output)
                    client.shutdownOutput()
                    upload.join(5000)
                }
            } else {
                check(reader.readLine().startsWith("GET "))
                while (!reader.readLine().isNullOrEmpty()) {}
                val response = "HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: ${port.toString().length}\r\n\r\n$port"
                output.write(response.encodeToByteArray())
            }
        }

        override fun close() {
            server.close()
            worker.join(5000)
        }
    }

    private fun graph(core: CoreType, inbound: Int, ports: List<Int>): ConfigDocument {
        val nodes = ports.map { NodeDefinition(name = "Local $it", protocol = NodeProtocol.Http, server = loopback, port = it) }
        val proxies = nodes.map { OutboundDefinition.Proxy(name = it.name, nodeId = it.id) }
        val chain = OutboundDefinition.Chain(name = "Chain", memberOutboundIds = proxies.map { it.id })
        val first = RouteAction.Outbound(proxies.first().id)
        val second = RouteAction.Outbound(proxies.last().id)
        return ConfigDocument(
            name = core.name, targetCore = core, nodes = nodes, outbounds = proxies + chain,
            inbounds = listOf(InboundDefinition(name = "local", type = InboundType.Mixed, port = inbound)),
            routeRules = listOf(
                RouteRule(name = "Parent", condition = RouteCondition.DomainSuffix("alpha.test"), action = first,
                    children = listOf(RouteRule(name = "Child", condition = RouteCondition.Port(8000, 8100), action = second))),
                RouteRule(name = "Double", condition = RouteCondition.Domain("chain.test"), action = RouteAction.Outbound(chain.id)),
                RouteRule(name = "Reject", condition = RouteCondition.Domain("deny.test"), action = RouteAction.Block),
                RouteRule(name = "Default", action = second),
            ),
        )
    }

    private fun fetch(port: Int, domain: String, destination: Int): String {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(loopback, port))
        return Socket(proxy).use { socket ->
            socket.soTimeout = 5000
            socket.connect(InetSocketAddress.createUnresolved(domain, destination), 5000)
            socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: $domain\r\nConnection: close\r\n\r\n".encodeToByteArray())
            val input = socket.getInputStream().bufferedReader()
            val status = input.readLine() ?: return@use ""
            check(status == "HTTP/1.1 200 OK") { status }
            val headers = generateSequence(input::readLine).takeWhile { it.isNotEmpty() }
            val length = headers.single { it.startsWith("Content-Length: ") }.substringAfter(": ").toInt()
            buildString { repeat(length) { append(input.read().toChar()) } }
        }
    }

    private fun request(port: Int, domain: String, destination: Int, vararg path: Int) {
        visits.clear()
        val response = try {
            fetch(port, domain, destination)
        } catch (error: SocketException) {
            if (path.isNotEmpty()) throw error
            ""
        }
        assertEquals(domain, path.toList(), visits.toList())
        assertEquals(domain, path.lastOrNull()?.toString().orEmpty(), response)
    }

    @Test
    fun geoIpUsesTheSuppliedDatFile() = runBlocking {
        for (core in listOf(CoreType.Mihomo, CoreType.Xray)) {
            val directory = files.newFolder()
            val geo = GeoResourceDefinition(name = "GeoIP", type = "geoip.dat", url = "https://example.org/geoip.dat")
            // A GeoIPList containing one CN entry for the documentation prefix 192.0.2.0/24.
            val asset = directory.resolve("geoip.dat").apply { writeBytes("0a0e0a02434e12080a04c00002001018".hexToByteArray()) }
            val context = GenerationContext(directory, resourceFiles = mapOf(geo.id to asset))
            val doc = ConfigDocument(name = "Geo", targetCore = core, geoResources = listOf(geo), routeRules = listOf(
                RouteRule(name = "Local database", condition = RouteCondition.GeoIp("CN"), action = RouteAction.Block),
            ))
            val file = CoreGeneratorFactory().create(core).generate(doc, context).mainFile
            val binary = File(System.getProperty("moonveil.hostCores"), "${core.directoryName}.exe")
            val args = if (core == CoreType.Mihomo) listOf("-t", "-d", ".", "-f", file.name)
                else listOf("run", "-test", "-config", file.name)
            val check = ProcessBuilder(listOf(binary.absolutePath) + args).directory(directory).redirectErrorStream(true)
            check.environment()["XRAY_LOCATION_ASSET"] = directory.absolutePath
            check.output()
            assertEquals(16L, asset.length())
        }
    }

    @Test fun mihomo() = verify(CoreType.Mihomo)
    @Test fun xray() = verify(CoreType.Xray)
    @Test fun singBox() = verify(CoreType.SingBox)

    private fun verify(core: CoreType) = runBlocking {
        Endpoint().use { exit ->
            Endpoint(exit).use { entry ->
                val (port, controller) = listener().use { a -> listener().use { b -> a.localPort to "$loopback:${b.localPort}" } }
                val doc = graph(core, port, listOf(entry.port, exit.port))
                val raw = verify(doc, port, controller, entry.port, exit.port)
                val imported = RawConfigImporter().import(raw, core, "Imported")
                verify(imported, port, controller, entry.port, exit.port)
            }
        }
        Unit
    }

    private suspend fun verify(doc: ConfigDocument, port: Int, controller: String, a: Int, b: Int): String {
        val core = doc.targetCore
        val directory = files.newFolder()
        val context = GenerationContext(directory, controller)
        val file = CoreGeneratorFactory().create(core).generate(doc, context).mainFile
        val binary = File(System.getProperty("moonveil.hostCores"), "${core.directoryName}.exe")
        fun command(vararg args: String) = ProcessBuilder(binary.absolutePath, *args).directory(directory).redirectErrorStream(true)
        val start = when (core) {
            CoreType.Mihomo -> {
                command("-t", "-d", ".", "-f", file.name).output()
                command("-d", ".", "-f", file.name)
            }
            CoreType.Xray -> {
                command("run", "-test", "-config", file.name).output()
                command("run", "-config", file.name)
            }
            CoreType.SingBox -> {
                command("check", "-c", file.name).output()
                command("run", "-c", file.name)
            }
        }
        val log = directory.resolve("core.log")
        val process = start.redirectOutput(log).start()
        try {
            // Mihomo opens listeners before its routing table accepts external traffic.
            withTimeout(10000) {
                while (true) {
                    check(process.isAlive) { log.readText() }
                    val reply = try {
                        fetch(port, "ready.test", 443)
                    } catch (_: SocketException) {
                        ""
                    }
                    if (reply.isNotEmpty()) {
                        assertEquals(b.toString(), reply)
                        break
                    }
                    delay(50)
                }
            }
            request(port, "www.alpha.test", 443, a)
            request(port, "www.alpha.test", 8000, b)
            request(port, "www.alpha.test", 8100, b)
            request(port, "chain.test", 443, a, b)
            request(port, "deny.test", 443)
            request(port, "other.test", 443, b)
            if (core == CoreType.Xray) {
                val report = JSONObject(command("moonveil-status", controller).output())
                assertTrue(report.getJSONArray("traffic").length() > 0)
                assertEquals(5, report.getJSONArray("rules").length())
            } else {
                val client = MihomoControllerClient("http://$controller", "", core)
                assertTrue(client.version().isNotBlank())
                assertTrue(client.rules().isNotEmpty())
                if (core == CoreType.Mihomo) assertTrue(client.providers().any { it.type == "proxies" })
                assertTrue(client.connectionSnapshot().first.download > 0)
            }
            return file.readText()
        } finally {
            process.destroy()
            if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroyForcibly().waitFor()
        }
    }
}
