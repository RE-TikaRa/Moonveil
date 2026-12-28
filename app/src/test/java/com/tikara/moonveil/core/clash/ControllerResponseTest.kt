package com.tikara.moonveil.core.clash

import com.sun.net.httpserver.HttpServer
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.RouteCondition
import com.tikara.moonveil.core.config.UserIdentity
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.ui.runtime.conditions
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerResponseTest {
    @Test
    fun subtitlePatternsPreserveTheOriginalSelectorKeyAndGroupNames() {
        val client = MihomoControllerClient("", "", CoreType.Mihomo, subtitlePattern = Regex("x[0-9]+", RegexOption.IGNORE_CASE))
        val groups = client.decodeProxyGroups(org.json.JSONObject("""{"proxies":{
            "Region X2":{"type":"VMess"},"Other":{"type":"Shadowsocks"},
            "Route X3":{"type":"Selector","all":["Region X2","Other"],"now":"Region X2"}
        }}"""))
        val group = groups.single()
        assertEquals("Route X3", group.name)
        assertEquals("Region X2", group.now)
        assertEquals("Region", group.titles["Region X2"])
        assertEquals("X2", group.subtitles["Region X2"])
        assertEquals("Shadowsocks", group.subtitles["Other"])
        assertEquals(listOf("Region X2", "Other"), group.testable)
    }

    @Test
    fun latencyTargetsExpandGroupsWithoutTestingBuiltinsOrDuplicates() {
        controller(CoreType.Mihomo, "/proxies", """
            {"proxies":{
              "DIRECT":{"type":"Direct"},"REJECT":{"type":"Reject"},"PASS-RULE":{"type":"PassRule"},
              "Alpha":{"type":"Shadowsocks","history":[{"delay":12}]},
              "Beta":{"type":"VLESS","history":[{"delay":0}]},
              "Route":{"type":"Selector","all":["Alpha","Beta","DIRECT","PASS-RULE"]},
              "GLOBAL":{"type":"Selector","all":["Route","Alpha","REJECT","Loop"]},
              "Loop":{"type":"Selector","all":["GLOBAL"]}
            }}
        """) { client ->
            val groups = client.proxyGroups().associateBy { it.name }
            assertEquals(setOf("Alpha", "Beta"), groups.getValue("GLOBAL").testable.toSet())
            assertEquals(listOf("Alpha", "Beta"), groups.getValue("Route").testable)
            assertEquals(mapOf("Alpha" to 12L, "Beta" to -1L), groups.getValue("Route").delays)
        }
    }

    @Test
    fun mihomoGroupsFollowModeVisibilityAndConfigurationOrder() {
        controller(CoreType.Mihomo, "/proxies", """
            {"proxies":{
              "Auto":{"type":"URLTest","all":["Node"]},
              "GLOBAL":{"type":"Selector","all":["Route","Auto","Hidden","Node"]},
              "Hidden":{"type":"Selector","hidden":true,"all":["Node"]},
              "Node":{"type":"Shadowsocks"},
              "Route":{"type":"Selector","all":["Auto","Node"]}
            }}
        """) { client ->
            val state = MihomoRuntimeState(core = CoreType.Mihomo, mode = "rule", groups = client.proxyGroups())
            assertEquals(listOf("Route", "Auto"), state.visibleGroups(false).map { it.name })
            assertEquals("Route", state.visibleGroups(true).single().name)
            assertEquals(listOf("GLOBAL", "Route"), state.copy(mode = "Global").visibleGroups(true).map { it.name })
            assertTrue(state.copy(mode = "direct").visibleGroups(false).isEmpty())
            assertEquals(state.groups, state.copy(core = CoreType.SingBox).visibleGroups(true))
        }
    }

    private fun controller(core: CoreType, path: String, body: String, test: suspend (MihomoControllerClient) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext(path) { request ->
            val output = body.encodeToByteArray()
            request.sendResponseHeaders(200, output.size.toLong())
            request.responseBody.use { it.write(output) }
        }
        server.start()
        try {
            runBlocking { test(MihomoControllerClient("http://127.0.0.1:${server.address.port}", "", core)) }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun providerListsExcludeSyntheticGroupsAndKeepSameNamedRulesAndProxies() {
        controller(CoreType.Mihomo, "/providers/", """
            {"providers":{
              "Main":{"vehicleType":"HTTP","updatedAt":"2026-01-02T03:04:05Z"},
              "Default":{"vehicleType":"Compatible"}
            }}
        """) { client ->
            val all = client.providers()
            assertEquals(4, all.size)
            val providers = all.filter { it.updatable }
            assertEquals(listOf("proxies", "rules"), providers.map { it.type })
            assertTrue(providers.all { it.name == "Main" && it.updatedAt == java.time.Instant.parse("2026-01-02T03:04:05Z") })
        }
    }

    @Test
    fun ruleCountersDistinguishZeroFromUnavailable() {
        controller(CoreType.Mihomo, "/rules", """
            {"rules":[{"extra":{"hitCount":0}},{"extra":{"hitCount":4294967296}},{"type":"Match"}]}
        """) { client ->
            assertEquals(listOf(0L, 4294967296L, null), client.rules().map { it.hitCount })
        }
    }

    @Test
    fun singBoxUsesTheAndroidOwnerInsteadOfAPathOrUid() {
        controller(CoreType.SingBox, "/connections", """
            {"uploadTotal":100,"downloadTotal":200,"connections":[
              {"id":"a","metadata":{"sourceIP":"::1","sourcePort":"1234","host":"example.org",
                "destinationIP":"2001:db8::1","destinationPort":"443","processPath":"com.example.app (com.example.app)"}},
              {"id":"b","metadata":{"host":"2001:db8::2","destinationPort":"80","processPath":"10042"}},
              {"id":"c","metadata":{"processPath":"/bin/example (10042)"}}
            ]}
        """) { client ->
            val doc = ConfigDocument(name = "Test", targetCore = CoreType.SingBox)
            val (stats, connections) = client.connectionSnapshot()
            assertEquals(100L, stats.upload)
            assertEquals(200L, stats.download)
            val (app, uid, process) = connections
            assertEquals("[::1]:1234", app.source)
            assertEquals("example.org:443", app.destination)
            assertEquals(listOf(RouteCondition.Domain("example.org"), RouteCondition.DomainSuffix("example.org"),
                RouteCondition.IpCidr("2001:db8::1/128"), RouteCondition.Package("com.example.app"), RouteCondition.Port(443)),
                app.conditions(doc))
            assertEquals("[2001:db8::2]:80", uid.destination)
            assertEquals(listOf(RouteCondition.IpCidr("2001:db8::2/128"), RouteCondition.Port(80)), uid.conditions(doc))
            assertEquals(RouteCondition.ProcessPath("/bin/example"), process.conditions(doc).single())
        }
    }

    @Test
    fun mihomoAndroidOwnerCanBeUsedInPackageRules() {
        controller(CoreType.Mihomo, "/connections", """
            {"connections":[{"metadata":{"process":"com.example.app"}}]}
        """) { client ->
            val document = ConfigDocument(name = "Local", targetCore = CoreType.Mihomo)
            assertEquals(listOf(RouteCondition.Package("com.example.app")), client.connections().single().conditions(document))
        }
    }

    @Test
    fun mihomoAccountReferencesUseTheDocumentId() {
        controller(CoreType.Mihomo, "/connections", """
            {"connections":[{"id":"x","metadata":{"process":"service","processPath":"/bin/service",
              "destinationIP":"192.0.2.4","destinationIPASN":"AS64500","inboundUser":"alice"},
              "rule":"DomainSuffix","rulePayload":"example.org"}]}
        """) { client ->
            val user = UserIdentity(name = "alice")
            val doc = ConfigDocument(name = "Test", targetCore = CoreType.Mihomo, users = listOf(user))
            val connection = client.connections().single()
            assertEquals("AS64500", connection.destinationAsn)
            assertEquals("example.org", connection.rulePayload)
            assertEquals("service", connection.processName)
            assertTrue(connection.packageName.isEmpty())
            assertEquals(listOf(RouteCondition.IpCidr("192.0.2.4/32"), RouteCondition.User(user.id),
                RouteCondition.ProcessPath("/bin/service")), connection.conditions(doc))
        }
    }
}
