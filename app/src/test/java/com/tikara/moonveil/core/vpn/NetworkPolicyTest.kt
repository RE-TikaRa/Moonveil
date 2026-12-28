package com.tikara.moonveil.core.vpn

import com.tikara.moonveil.core.access.AccessMode
import com.tikara.moonveil.core.access.AppAccessSettings
import com.tikara.moonveil.core.config.PlatformNetworkPolicy
import com.tikara.moonveil.core.engine.DnsNetworks
import com.tikara.moonveil.core.pipeline.forSession
import com.tikara.moonveil.core.settings.AppSettings
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkPolicyTest {
    private val app = "com.tikara.moonveil"

    @Test
    fun dnsMovesOffALosingNetworkAndDiscardsStaleServers() {
        val updates = mutableListOf<String>()
        val networks = DnsNetworks { updates += it }
        val cellular = InetAddress.getByName("192.0.2.1")
        val wifi = InetAddress.getByName("2001:db8::2")
        networks.capabilities(1, 4, true, 1)
        networks.addresses(1, listOf(cellular), 2)
        networks.capabilities(2, 0, false, 3)
        networks.addresses(2, listOf(wifi), 4)
        networks.capabilities(2, 0, true, 5)
        networks.losing(2, 100, 6)
        networks.lost(2, 7)
        networks.lost(1, 8)
        assertEquals(listOf("192.0.2.1:53", "[${wifi.hostAddress}]:53", "192.0.2.1:53", ""), updates)
    }

    @Test
    fun handoverRefreshesIdenticalResolversButDuplicateEventsDoNot() {
        val updates = mutableListOf<String>()
        val networks = DnsNetworks { updates += it }
        val dns = listOf(InetAddress.getByName("192.0.2.1"))
        networks.capabilities(1, 0, true, 1)
        networks.addresses(1, dns, 2)
        networks.addresses(1, dns, 3)
        networks.capabilities(2, 4, true, 4)
        networks.addresses(2, dns, 5)
        networks.addresses(1, emptyList(), 6)
        assertEquals(listOf("192.0.2.1:53", "192.0.2.1:53"), updates)
    }

    @Test
    fun protectedMihomoSocketsAllowKernelStacksWithApplicationRouting() {
        val settings = AppSettings(tunStack = "system", dnsHijacking = false, allowBypass = true, systemProxy = true)
        val result = PlatformNetworkPolicy().forSession(true, AppAccessSettings(AccessMode.AllowList, setOf("client")),
            settings, app, protectedSockets = true)
        assertEquals(setOf("client", app), result.allowedApplications)
        assertTrue(result.disallowedApplications.isEmpty())
        assertEquals("system", result.tunStack)
        assertTrue(!result.dnsHijacking && result.allowBypass && result.systemProxy)
        val denied = PlatformNetworkPolicy().forSession(true, AppAccessSettings(AccessMode.DenyList, setOf(app, "client")),
            settings, app, protectedSockets = true)
        assertEquals(setOf("client"), denied.disallowedApplications)
    }

    @Test
    fun localListenersDoNotDependOnVpnApplicationSelection() {
        val policy = PlatformNetworkPolicy(ipv6Enabled = false)
        val settings = AppSettings(ipv4Enabled = false, bypassLan = true)
        for (packages in listOf(emptySet(), setOf(app))) {
            val access = AppAccessSettings(AccessMode.AllowList, packages)
            assertEquals(policy, policy.forSession(false, access, settings, app))
            assertTrue(runCatching { policy.forSession(true, access, settings, app) }.isFailure)
        }
    }

    @Test
    fun vpnUsesExactlyOneApplicationPolicyAndExcludesItsOwnProcess() {
        val policy = PlatformNetworkPolicy(allowedApplications = setOf(app, "document"))
        val settings = AppSettings(ipv6Enabled = false, bypassLan = true)
        val original = policy.forSession(true, AppAccessSettings(), settings, app)
        assertEquals(setOf("document"), original.allowedApplications)
        assertTrue(original.disallowedApplications.isEmpty())
        assertEquals(listOf("198.18.0.1/30"), original.tunAddresses)
        assertEquals(listOf("198.18.0.2"), original.tunDns)
        assertTrue(original.localNetworkBypass)
        val denied = policy.forSession(true, AppAccessSettings(AccessMode.DenyList, setOf("excluded")), settings, app)
        assertEquals(setOf("excluded", app), denied.disallowedApplications)
        assertTrue(denied.allowedApplications.isEmpty())
        val allowed = denied.forSession(true, AppAccessSettings(AccessMode.AllowList, setOf("client", app)), settings, app)
        assertEquals(setOf("client"), allowed.allowedApplications)
        assertTrue(allowed.disallowedApplications.isEmpty())
    }

    private fun InetAddress.bits() = address.joinToString("") { it.toUByte().toString(2).padStart(8, '0') }

    @Test
    fun complementaryAndExcludedRoutesAgreeAtSubnetBoundaries() {
        val skipped = listOf("10.0.0.0", "10.255.255.255", "172.16.0.0", "172.31.255.255", "192.168.0.0",
            "192.168.255.255", "169.254.0.1", "169.254.255.255", "fc00::", "fdff::1", "fe80::1", "febf::1")
        val included = listOf("9.255.255.255", "11.0.0.0", "172.15.255.255", "172.32.0.0", "192.167.255.255",
            "192.169.0.0", "169.253.255.255", "169.255.0.0", "2001:db8::1", "fbff::1", "fe00::1", "fec0::1")
        for (modern in listOf(true, false)) {
            for (bypass in listOf(true, false)) {
                val policy = PlatformNetworkPolicy(localNetworkBypass = bypass)
                val routes = mutableMapOf<Pair<Int, String>, Boolean>()
                fun record(address: InetAddress, prefix: Int, allow: Boolean) {
                    val key = address.address.size to address.bits().take(prefix)
                    assertTrue(routes.put(key, allow) == null)
                }
                policy.routes(
                    includeRoute = { address, length -> record(address, length, true) },
                    excludeRoute = if (modern) { address, length -> record(address, length, false) } else null,
                )
                for (literal in skipped + included + policy.tunDns) {
                    val address = InetAddress.getByName(literal)
                    val bits = address.bits()
                    val decision = routes.filterKeys { (size, prefix) ->
                        size == address.address.size && bits.startsWith(prefix)
                    }.maxByOrNull { it.key.second.length }?.value ?: false
                    assertEquals("$literal · excludeRoute=$modern · bypass=$bypass", !bypass || literal !in skipped, decision)
                }
            }
        }
    }

    @Test
    fun ipv6OnlyPolicyNeverAddsAnIpv4Route() {
        val policy = PlatformNetworkPolicy(ipv4Enabled = false, localNetworkBypass = true)
        val addresses = mutableSetOf<InetAddress>()
        policy.routes({ address, _ -> addresses += address }, { address, _ -> addresses += address })
        assertTrue(addresses.all { it.address.size == 16 })
        assertTrue(InetAddress.getByName(policy.tunDns.single()) in addresses)
    }
}
