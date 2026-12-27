package com.tikara.moonveil.core.config

import com.tikara.moonveil.core.generator.GenerationContext
import com.tikara.moonveil.core.generator.MihomoConfigGenerator
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.pipeline.JsonMergePatch
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigModelTest {
    @Test
    fun subscriptionKeepsOneCoreAndPreservesItsSourceAcrossEdits() {
        val doc = ConfigDocument(name = "Test", targetCore = CoreType.Xray,
            source = ConfigSource("https://example.org/sub", 60, "App", true, 42))
        val raw = ConfigCodec.encode(doc)
        assertEquals(doc, ConfigCodec.decode(raw))
        val conflict = org.json.JSONObject(raw)
        conflict.getJSONObject("source").put("core", "Mihomo")
        assertTrue(runCatching { ConfigCodec.decode(conflict.toString()) }.isFailure)
    }

    @Test
    fun validatorFindsUnknownOutboundAndCycle() {
        val firstId = java.util.UUID.randomUUID().toString()
        val secondId = java.util.UUID.randomUUID().toString()
        val first = OutboundDefinition.Chain(
            id = firstId,
            name = "First",
            memberOutboundIds = listOf(secondId),
        )
        val second = OutboundDefinition.Chain(
            id = secondId,
            name = "Second",
            memberOutboundIds = listOf(firstId),
        )
        val document = ConfigDocument(
            name = "Invalid",
            targetCore = CoreType.Mihomo,
            outbounds = listOf(first, second),
            routeRules = listOf(
                RouteRule(
                    name = "Broken",
                    action = RouteAction.Outbound("missing"),
                ),
            ),
        )

        val result = ConfigValidator.validate(document)

        assertFalse(result.isValid)
        assertTrue(result.issues.any { it.path == "routeRules[0].action.outboundId" })
        assertTrue(result.issues.any { it.path == "outbounds" && "First" in it.message && "Second" in it.message })
    }

    @Test
    fun mihomoRequiresWireGuardPeerSettings() {
        val document = ConfigDocument(
            name = "Unsupported",
            targetCore = CoreType.Mihomo,
            nodes = listOf(
                NodeDefinition(
                    name = "WireGuard",
                    protocol = NodeProtocol.WireGuard,
                    server = "example.com",
                    port = 51820,
                ),
            ),
        )

        val result = MihomoConfigGenerator().validate(document, GenerationContext(java.io.File("build/test-artifacts")))

        assertFalse(result.isValid)
        assertTrue(result.issues.any { it.path == "nodes[0].protocol" })
    }

    @Test
    fun validatorFindsUnknownDnsActionTarget() {
        val document = ConfigDocument(
            name = "Invalid DNS",
            targetCore = CoreType.Mihomo,
            routeRules = listOf(
                RouteRule(
                    name = "DNS",
                    action = RouteAction.Dns("missing-dns"),
                ),
            ),
        )

        val result = ConfigValidator.validate(document)

        assertFalse(result.isValid)
        assertTrue(result.issues.any { it.path.contains("dnsId") })
    }

    @Test
    fun mihomoGeneratorReportsPackageRuleInsideConjunction() {
        val document = ConfigDocument(
            name = "Unsupported routes",
            targetCore = CoreType.Mihomo,
            routeRules = listOf(
                RouteRule(
                    name = "Package",
                    condition = RouteCondition.All(listOf(
                        RouteCondition.Network("tcp"),
                        RouteCondition.Package("com.example.app"),
                    )),
                    action = RouteAction.Direct,
                ),
            ),
        )

        val result = MihomoConfigGenerator().validate(document, GenerationContext(java.io.File("build/test-artifacts")))

        assertFalse(result.isValid)
        assertTrue(result.issues.any { it.path == "routeRules[0]" })
    }

    @Test
    fun decodingIsolatesNewerAndMismatchedRevisions() {
        val doc = ConfigDocument(name = "Local", targetCore = CoreType.Xray, revision = 2)
        val row = ConfigDocumentEntity(doc.id, 3, 2, doc.name, "Xray", ConfigCodec.encode(doc), 1)
        val rows = listOf(row.copy(payloadJson = """{"schemaVersion":999}"""), row, row.copy(revision = 3))
        val library = ConfigLibrary.read(rows)

        assertEquals(listOf(doc), library.documents)
        assertEquals(listOf(2L, 3L), library.unreadable.map { it.revision })
    }

    @Test
    fun oldDocumentsKeepTheirIdentifiersAndGainTransformDefaults() {
        val doc = ConfigDocument(name = "Local", targetCore = CoreType.Mihomo, revision = 4)
        val original = JSONObject(ConfigCodec.encode(doc)).put("schemaVersion", 1)
        original.remove("merges")
        original.remove("acknowledgedCapabilities")

        assertEquals(doc, ConfigCodec.decode(ConfigMigration.migrate(original.toString())))
    }

    @Test
    fun mergeReplacesArraysAndRemovesNestedKeysWithoutChangingTheSource() {
        val source = JSONObject("""{"dns":{"servers":["a","b"],"hosts":{},"enabled":true}}""")
        val patch = JSONObject("""{"dns":{"servers":["c"],"hosts":null}}""")
        val result = JsonMergePatch.apply(source, patch).getJSONObject("dns")

        assertTrue(result.getBoolean("enabled"))
        assertFalse(result.has("hosts"))
        assertEquals("[\"c\"]", result.getJSONArray("servers").toString())
        assertTrue(source.getJSONObject("dns").has("hosts"))
        assertEquals(2, source.getJSONObject("dns").getJSONArray("servers").length())
    }
}
