package com.tikara.moonveil.core.generator

import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.mihomoFields
import com.tikara.moonveil.core.config.values
import com.tikara.moonveil.core.model.CoreType
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MihomoSettingsTest {
    private val context = GenerationContext(File("."), controllerSecret = "local")

    @Test
    fun androidKeepsSupportedListenersAndLeavesInvalidTypesForValidation() {
        val raw = """{
            "interface-name":"eth0","routing-mark":42,"tun":{"enable":true},
            "listeners":[{"type":"tun"},{"type":"mixed","port":8123},{"type":"redir"},{"type":"tproxy"},{"type":"invalid"}]
        }"""
        val profile = prepareMihomo(JSONObject(raw), context, native = true)
        assertFalse(profile.has("interface-name"))
        assertFalse(profile.has("routing-mark"))
        assertFalse(profile.has("tun"))
        assertFalse(profile.has("mixed-port"))
        val listeners = profile.getJSONArray("listeners")
        assertEquals(2, listeners.length())
        assertEquals(8123, listeners.getJSONObject(0).getInt("port"))
        assertEquals("invalid", listeners.getJSONObject(1).getString("type"))
    }

    @Test
    fun localProxyDefaultsApplyAfterRemovingPlatformListeners() {
        val raw = """{"listeners":[{"type":"tun"},{"type":"redir"},{"type":"tproxy"}]}"""
        val local = context.copy(tunEnabled = false)
        assertEquals(7890, prepareMihomo(JSONObject(raw), local, native = true).getInt("mixed-port"))
        assertFalse(prepareMihomo(JSONObject(raw), local.copy(tunEnabled = true), native = true).has("mixed-port"))
        val disabled = local.copy(mihomo = mapOf("mixed-port" to "0"))
        assertEquals(0, prepareMihomo(JSONObject(raw), disabled, native = true).getInt("mixed-port"))
    }

    @Test
    fun activeDnsReflectsOverridesAndHidesUrlCredentials() {
        val profile = JSONObject("""{"dns":{"enable":true,"enhanced-mode":"fake-ip"}}""")
        val result = prepareMihomo(profile, context.copy(mihomo = mapOf(
            "dns.enhanced-mode" to "redir-host", "dns.nameserver-policy" to "+.example.org=127.0.0.1",
            "dns.nameserver" to "https://user:secret@dns.example.org/key?token=secret#group\nsystem://",
        )))
        val dns = requireNotNull(result.dnsSummary())
        assertEquals("redir-host", dns.mode)
        assertEquals(listOf("https://dns.example.org", "system://"), dns.servers)
        assertEquals(1, dns.policies)
    }

    @Test
    fun runtimeCachesFakeAddressesButKeepsSelectorsScopedToTheProfile() {
        val runtime = context.copy(runtime = true)
        val profile = prepareMihomo(JSONObject(), runtime).getJSONObject("profile")
        assertTrue(profile.getBoolean("store-fake-ip"))
        assertFalse(profile.getBoolean("store-selected"))
        val disabled = JSONObject("""{"profile":{"store-fake-ip":false}}""")
        assertFalse(prepareMihomo(disabled, runtime).getJSONObject("profile").getBoolean("store-fake-ip"))
        assertFalse(prepareMihomo(JSONObject(), context).has("profile"))
    }

    @Test
    fun nativeProfilesWithoutEnabledDnsUseTheAndroidResolversInBothModes() {
        for (tun in listOf(false, true)) {
            val mode = context.copy(tunEnabled = tun)
            for (raw in listOf("{}", """{"dns":{}}""", """{"dns":{"enable":false}}""")) {
                val dns = prepareMihomo(JSONObject(raw), mode, native = true).getJSONObject("dns")
                assertTrue(dns.getBoolean("enable"))
                assertEquals("fake-ip", dns.getString("enhanced-mode"))
                assertEquals(listOf("223.5.5.5", "119.29.29.29", "8.8.4.4", "1.0.0.1", "system://"), dns.values("nameserver"))
            }
            val custom = mode.copy(mihomo = mapOf("dns.nameserver" to "127.0.0.1", "clash-for-android.append-system-dns" to "false"))
            val partial = prepareMihomo(JSONObject(), custom, native = true).getJSONObject("dns")
            assertEquals(listOf("127.0.0.1"), partial.values("nameserver"))
            val profile = JSONObject("""{"dns":{"enable":false,"nameserver":["127.0.0.1"]}}""")
            val forced = mode.copy(mihomo = mapOf("dns.enable" to "true"))
            val dns = prepareMihomo(profile, forced, native = true).getJSONObject("dns")
            assertEquals(listOf("127.0.0.1"), dns.values("nameserver"))
            assertTrue(runCatching { prepareMihomo(JSONObject("""{"dns":{"enable":"invalid"}}"""), mode, native = true) }.isFailure)
        }
    }

    @Test
    fun partialOverridesPreserveOtherFieldsAndExplicitEmptyListsClear() {
        val config = JSONObject("""{
            "external-controller":"0.0.0.0:9000","external-controller-tls":":9001","secret":"remote",
            "external-controller-cors":{"allow-private-network":true},
            "dns":{"enable":true,"nameserver":["127.0.0.1"],"fallback":["1.1.1.1"],"fallback-filter":{"geoip":true}},
            "sniffer":{"sniff":{"http":{"ports":["80"]}}}
        }""")
        val result = prepareMihomo(config, context.copy(mihomo = mapOf(
            "dns.fallback" to "", "dns.fallback-filter.domain" to "+.example.org",
            "dns.nameserver-policy" to "geosite:cn,private=https://example.org/dns?a=b",
            "external-controller-cors.allow-origins" to "https://example.org",
            "sniffer.sniff.HTTP.override-destination" to "false",
            "clash-for-android.append-system-dns" to "true",
        )))
        val dns = result.getJSONObject("dns")
        assertEquals(listOf("127.0.0.1", "system://"), dns.values("nameserver"))
        assertTrue(dns.values("fallback").isEmpty())
        assertTrue(dns.getJSONObject("fallback-filter").getBoolean("geoip"))
        assertEquals("https://example.org/dns?a=b", dns.getJSONObject("nameserver-policy").getString("geosite:cn,private"))
        assertEquals("local", result.getString("secret"))
        assertEquals(context.controllerAddress, result.getString("external-controller"))
        assertFalse(result.has("external-controller-tls"))
        assertTrue(result.getJSONObject("external-controller-cors").getBoolean("allow-private-network"))
        val http = result.getJSONObject("sniffer").getJSONObject("sniff").getJSONObject("http")
        assertEquals(listOf("80"), http.values("ports"))
        assertFalse(http.getBoolean("override-destination"))
    }

    @Test
    fun compiledProfilesRespectDisabledPortsAndBuiltInDns() {
        val options = mapOf("mixed-port" to "0", "port" to "8123", "dns.enable" to "false",
            "dns.nameserver" to "invalid", "external-controller" to "0.0.0.0:10090", "secret" to "chosen")
        val graph = CompiledGraph(ConfigDocument(name = "Test", targetCore = CoreType.Mihomo), context.copy(mihomo = options))
        val config = MihomoConfigGenerator().encode(graph)
        assertEquals(8123, config.getInt("port"))
        assertEquals(0, config.getInt("mixed-port"))
        assertEquals(0, config.getJSONArray("listeners").length())
        assertEquals("127.0.0.1:10090", config.getString("external-controller").controllerClientAddress())
        assertEquals("chosen", config.getString("secret"))
        val dns = config.getJSONObject("dns")
        assertEquals("fake-ip", dns.getString("enhanced-mode"))
        assertEquals("28.0.0.0/8", dns.getString("fake-ip-range"))
        assertEquals(listOf("223.5.5.5", "119.29.29.29", "8.8.4.4", "1.0.0.1", "system://"), dns.values("nameserver"))
        assertEquals(13, dns.values("fake-ip-filter").size)
    }

    @Test
    fun malformedSettingsAreRejectedInsteadOfDiscarded() {
        for ((path, input) in listOf("port" to "70000", "hosts" to "broken", "dns.nameserver-policy" to "a=b\na=c",
            "dns.listen" to "bad", "sniffer.sniff.QUIC.ports" to "9000-1", "authentication" to "no-password",
            "mode" to "invalid", "sniffer.enable" to "yes")) {
            assertTrue(path, runCatching { mihomoFields.getValue(path).parse(input) }.isFailure)
        }
        assertTrue(runCatching { prepareMihomo(JSONObject(), context.copy(mihomo = mapOf("external-controller-tls" to ":9443"))) }.isFailure)
    }
}
