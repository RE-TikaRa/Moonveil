package com.tikara.moonveil.core.config

import com.tikara.moonveil.core.model.CoreType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeImportTest {
    private val importer = RawConfigImporter()

    private fun unsupported(core: CoreType, raw: String, field: String) {
        val error = runCatching { importer.import(raw, core, "Source") }.exceptionOrNull()
        assertTrue("$core $field · $error", error?.message.orEmpty().contains(field))
        assertFalse(error?.message.orEmpty().contains("confidential"))
    }

    @Test
    fun xrayAccountsFollowTheNativeAuthenticationSettings() {
        val raw = """
            {"inbounds":[
                {"tag":"http","protocol":"http","port":7001,"settings":{"accounts":[{"user":"local","pass":"pass"}]}},
                {"tag":"socks","protocol":"socks","port":7002,"settings":{"auth":"password","accounts":[{"user":"local","pass":"pass"}]}}
            ]}
        """
        val doc = importer.import(raw, CoreType.Xray, "Source")
        assertEquals("pass", doc.users.single().credential)
        assertEquals(listOf(doc.users.single().id), doc.inbounds.first().userIds)
        assertEquals(doc.inbounds.first().userIds, doc.inbounds.last().userIds)
        unsupported(CoreType.Xray, raw.replace("password", "noauth"), "inbounds[1].settings.auth")
    }

    @Test
    fun conversionNamesUnrepresentableEndpointOptionsWithoutTheirValues() {
        unsupported(CoreType.Xray, """
            {"outbounds":[{"protocol":"http","tag":"proxy","settings":{"address":"localhost","port":1080},
              "streamSettings":{"security":"tls","tlsSettings":{"alpn":["confidential"]}}}]}
        """, "outbounds[0].streamSettings.tlsSettings.alpn")
        unsupported(CoreType.Xray, """
            {"outbounds":[{"protocol":"freedom","tag":"direct","settings":{"redirect":"confidential"}}]}
        """, "outbounds[0].settings.redirect")
        unsupported(CoreType.Mihomo, """
            proxies:
              - name: proxy
                type: vmess
                network: ws
                ws-opts:
                  headers:
                    Authorization: confidential
        """.trimIndent(), "proxies[0].ws.headers.Authorization")
        unsupported(CoreType.SingBox, """
            {"outbounds":[{"type":"http","tag":"proxy","tls":{"enabled":true,"certificate":"confidential"}}]}
        """, "outbounds[0].tls.certificate")
    }

    @Test
    fun unsupportedRoutingConditionsCannotChangeTheTargetByOmission() {
        unsupported(CoreType.SingBox, """
            {"outbounds":[{"type":"direct","tag":"direct"}],
             "route":{"rules":[{"type":"logical","mode":"or","invert":true,"outbound":"direct",
               "rules":[{"domain":"example.org"}]}]}}
        """, "route.rules.invert")
        unsupported(CoreType.Xray, """
            {"routing":{"balancers":[{"tag":"pool","selector":["proxy"],"fallbackTag":"confidential"}]}}
        """, "routing.balancers[0].fallbackTag")
        unsupported(CoreType.Mihomo, """
            proxy-groups:
              - name: Auto
                type: select
                include-all: true
        """.trimIndent(), "proxy-groups[0].include-all")
    }
}
