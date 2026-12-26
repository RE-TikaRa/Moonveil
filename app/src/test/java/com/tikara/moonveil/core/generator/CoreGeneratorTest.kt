package com.tikara.moonveil.core.generator

import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.GeoResourceDefinition
import com.tikara.moonveil.core.config.GroupType
import com.tikara.moonveil.core.config.InboundDefinition
import com.tikara.moonveil.core.config.InboundType
import com.tikara.moonveil.core.config.NodeDefinition
import com.tikara.moonveil.core.config.NodeProtocol
import com.tikara.moonveil.core.config.OutboundDefinition
import com.tikara.moonveil.core.config.ProviderResourceDefinition
import com.tikara.moonveil.core.config.RawConfigImporter
import com.tikara.moonveil.core.config.RouteAction
import com.tikara.moonveil.core.config.RouteCondition
import com.tikara.moonveil.core.config.RouteRule
import com.tikara.moonveil.core.config.UserIdentity
import com.tikara.moonveil.core.config.objects
import com.tikara.moonveil.core.config.values
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.runtime.localProxies
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CoreGeneratorTest {
    @get:Rule val temp = TemporaryFolder()

    private val nodes = listOf("出口 1", "出口 10").mapIndexed { index, name ->
        NodeDefinition(name = name, protocol = NodeProtocol.Http, server = "127.0.0.1", port = 8100 + index)
    }
    private val proxies = nodes.map { OutboundDefinition.Proxy(name = it.name, nodeId = it.id) }
    private val members = proxies.map { it.id }
    private val chain = OutboundDefinition.Chain(name = "Chain", memberOutboundIds = members)
    private val group = OutboundDefinition.Group(name = "Select", type = GroupType.Selector, memberOutboundIds = members)
    private val suffix = RouteCondition.DomainSuffix("example.org")
    private val range = RouteCondition.Port(8000, 8100)
    private val rule = RouteRule(
        name = "Parent", condition = suffix, action = RouteAction.Outbound(group.id),
        children = listOf(RouteRule(name = "Child", condition = range, action = RouteAction.Outbound(chain.id))),
    )
    private val account = UserIdentity(name = "local", credential = "test")
    private val document = ConfigDocument(
        name = "Local", targetCore = CoreType.Mihomo, nodes = nodes, outbounds = proxies + chain + group,
        users = listOf(account), inbounds = listOf(
            InboundDefinition(name = "mixed", type = InboundType.Mixed, port = 7890, userIds = listOf(account.id)),
        ),
        routeRules = listOf(rule, RouteRule(name = "Default", action = RouteAction.Block)),
    )

    @Test
    fun childConditionsRefineTheParentAndDoNotShadowItsRemainder() {
        val routes = compileRoutes(document.routeRules)
        assertEquals(listOf(RouteCondition.All(listOf(suffix, range)), suffix, RouteCondition.Always), routes.map { it.condition })
        assertEquals(listOf(rule.children.single().action, rule.action, RouteAction.Block), routes.map { it.action })

        val catchAll = rule.copy(children = listOf(RouteRule(name = "Child", action = RouteAction.Direct)))
        val scoped = compileRoutes(listOf(catchAll)).single()
        assertEquals(suffix, scoped.condition)
        assertEquals(RouteAction.Direct, scoped.action)
    }

    @Test
    fun allCoresRoundTripListenersRulesAndChainOrder() = runBlocking {
        for (core in CoreType.entries) {
            val context = GenerationContext(temp.newFolder(core.directoryName))
            val generator = CoreGeneratorFactory().create(core)
            val doc = document.copy(targetCore = core, acknowledgedCapabilities = setOf("Xray.outbounds.group.selector"))
            val file = generator.generate(doc, context).mainFile
            val root = JSONObject(file.readText())
            assertEquals(7890, localProxies(root, core).single().port)

            val imported = RawConfigImporter().import(file.readText(), core, "Imported")
            val user = imported.users.single()
            assertEquals(account.copy(id = user.id), user)
            assertEquals(user.id, imported.inbounds.single().userIds.single())
            // Xray serializes conjuncts as fields of one JSON object.
            val conjunction = imported.routeRules.first().condition as RouteCondition.All
            assertEquals(2, conjunction.children.size)
            assertEquals(setOf(suffix, range), conjunction.children.toSet())
            assertEquals(listOf(suffix, RouteCondition.Always), imported.routeRules.drop(1).map { it.condition })
            val route = imported.routeRules.first().action as RouteAction.Outbound
            val target = imported.outbounds.single { it.id == route.outboundId } as OutboundDefinition.Chain
            val ports = target.memberOutboundIds.map { id ->
                val proxy = imported.outbounds.single { it.id == id } as OutboundDefinition.Proxy
                imported.nodes.single { it.id == proxy.nodeId }.port
            }
            assertEquals(listOf(8100, 8101), ports)
            if (core == CoreType.Xray) {
                val block = imported.routeRules.last().action as RouteAction.Outbound
                assertTrue(imported.outbounds.single { it.id == block.outboundId } is OutboundDefinition.Block)
                val handler = root.objects("outbounds").single { it.getString("tag") == "block" }
                assertEquals("freedom", handler.getString("protocol"))
                val firewall = handler.getJSONObject("settings").objects("firewall").single()
                assertEquals("block", firewall.getString("action"))
                assertEquals(0, firewall.getInt("delay"))
                firewall.put("port", 80)
                assertTrue(runCatching { RawConfigImporter().import(root.toString(), core, "Filtered") }.isFailure)
            }
            if (core == CoreType.SingBox) {
                val modes = root.getJSONObject("route").objects("rules").filter { it.has("clash_mode") }
                assertEquals(listOf("Direct", "Global"), modes.map { it.getString("clash_mode") })
                assertEquals("GLOBAL", modes.last().getString("outbound"))
            }
        }
    }

    @Test
    fun providerFormatAndGeoFileSelectionMustMatchTheTarget() = runBlocking {
        val dat = GeoResourceDefinition(name = "GeoIP", type = "geoip", url = "https://example.org/geoip.dat")
        val mmdb = GeoResourceDefinition(name = "Country", type = "country.mmdb", url = "https://example.org/Country.mmdb")
        val files = listOf(dat, mmdb).associate { it.id to temp.newFile(requireNotNull(it.fileName)) }
        val context = GenerationContext(temp.newFolder(), resourceFiles = files)
        val generator = MihomoConfigGenerator()
        for (geo in listOf(dat, mmdb)) {
            val doc = document.copy(geoResources = listOf(geo))
            val file = generator.generate(doc, context).mainFile
            assertEquals(geo == dat, JSONObject(file.readText()).getBoolean("geodata-mode"))
        }
        assertFalse(generator.validate(document.copy(geoResources = listOf(dat, mmdb)), context).isValid)
        val xray = document.copy(targetCore = CoreType.Xray, geoResources = listOf(mmdb))
        assertTrue(XrayConfigGenerator().validate(xray, context).issues.any { it.path == "geoResources[0].type" })
        val mrs = ProviderResourceDefinition(name = "Rules", type = "rule", format = "mrs", url = "https://example.org/rules.mrs")
        assertFalse(generator.validate(document.copy(providers = listOf(mrs)), context).isValid)
        assertTrue(generator.validate(document.copy(providers = listOf(mrs.copy(behavior = "domain"))), context).isValid)
        assertFalse(generator.validate(document.copy(providers = listOf(mrs.copy(format = "srs"))), context).isValid)
    }

    @Test
    fun nativeXrayKeepsOneTunnelAndResolverAcrossImports() {
        val config = JSONObject("""
            {
              "inbounds": [{"protocol":"tun","tag":"android"}],
              "outbounds": [{"protocol":"freedom","tag":"exit"}],
              "routing": {"rules":[{"port":53,"outboundTag":"exit"}]}
            }
        """)
        val context = GenerationContext(temp.newFolder(), tunEnabled = true)
        repeat(2) { prepareXray(config, context, "android") }

        val tunnel = config.objects("inbounds").single()
        assertEquals("android", tunnel.getString("tag"))
        assertEquals("android", tunnel.getJSONObject("settings").getString("name"))
        assertEquals("android", RawConfigImporter().import(config, CoreType.Xray, "VPN").inbounds.single().name)
        assertEquals(listOf("exit", "moonveil-dns"), config.objects("outbounds").map { it.getString("tag") })
        val rules = config.getJSONObject("routing").objects("rules")
        assertEquals(listOf("moonveil-dns", "exit"), rules.map { it.getString("outboundTag") })
        assertEquals(listOf("android"), rules.first().values("inboundTag"))

        prepareXray(config, context.copy(tunEnabled = false), "android")
        val listener = config.objects("inbounds").single()
        assertEquals("mixed", listener.getString("protocol"))
        assertEquals("127.0.0.1", listener.getString("listen"))
        assertEquals(7890, localProxies(config, CoreType.Xray).single().port)
        listener.put("port", 7891)
        prepareXray(config, context, "android")
        assertEquals(7891, localProxies(config, CoreType.Xray).single().port)
        assertEquals(2, config.objects("inbounds").size)
    }

    @Test
    fun manualXraySelectionRequiresAcknowledgementAndStartsOnTheChosenMember() = runBlocking {
        val doc = document.copy(targetCore = CoreType.Xray)
        val generator = XrayConfigGenerator()
        val context = GenerationContext(temp.newFolder(), selections = mapOf(group.id to members.last()))
        val issue = generator.validate(doc, context).issues.single()
        assertEquals("Xray.outbounds.group.selector", issue.capability)

        val accepted = doc.copy(acknowledgedCapabilities = setOf(requireNotNull(issue.capability)))
        val config = JSONObject(generator.generate(accepted, context).mainFile.readText())
        val balancer = config.getJSONObject("routing").objects("balancers").single()
        assertEquals(listOf(members.last()), balancer.values("selector"))
        val fallback = group.copy(type = GroupType.Fallback)
        val unsupported = accepted.copy(outbounds = proxies + chain + fallback)
        assertFalse(generator.validate(unsupported, context).isValid)
        assertTrue(generator.validate(unsupported, context).issues.all { it.capability == null })
    }
}
