package com.tikara.moonveil.core.runtime

import com.tikara.moonveil.core.config.PlatformNetworkPolicy
import com.tikara.moonveil.core.model.CoreType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeUpdateTest {
    private val session = CoreSession(
        StartRequest("active", true), "", CoreType.SingBox, 4, "Local", PlatformNetworkPolicy(), "", "",
        resourceIds = setOf("rules"),
    )

    @Test
    fun overridesReloadOnlyMihomoAndKeepMatchingVpnInterfaces() {
        val active = session.copy(coreType = CoreType.Mihomo)
        assertEquals(active.revision, RuntimeUpdate.Overrides.revisionFor(active))
        assertNull(RuntimeUpdate.Overrides.revisionFor(session))
        assertTrue(active.canReload(active.copy(revision = 5)))
        assertFalse(active.canReload(active.copy(policy = active.policy.copy(tunStack = "mixed"))))
        assertFalse(active.canReload(active.copy(request = StartRequest("active", false))))
        assertFalse(active.canReload(session))
    }

    @Test
    fun downloadedContentOnlyReloadsItsConsumers() {
        assertEquals(5L, RuntimeUpdate.Profile("active", 5).revisionFor(session))
        assertNull(RuntimeUpdate.Profile("active", 4).revisionFor(session))
        assertNull(RuntimeUpdate.Profile("active", 3).revisionFor(session))
        assertNull(RuntimeUpdate.Profile("other", 5).revisionFor(session))
        assertEquals(4L, RuntimeUpdate.Resource("rules").revisionFor(session))
        assertNull(RuntimeUpdate.Resource("other").revisionFor(session))
    }

    @Test
    fun connectionRuleCanOpenANewGraphOnlyFromItsOriginatingSession() {
        val update = RuntimeUpdate.Profile("copy", 1, session)
        assertEquals(1L, update.revisionFor(session))
        assertNull(update.revisionFor(session.copy()))
        assertNull(update.revisionFor(session.copy(request = StartRequest("copy", true))))
    }

    @Test
    fun restoreWaitsForActivationOrStopAndRejectsStaleRequests() = runBlocking {
        for (revision in listOf(2L, null)) {
            val update = RuntimeUpdate.Restore(session, revision)
            update.apply(session) {
                assertEquals(revision, it)
                assertFalse(update.result.isCompleted)
            }
            assertTrue(update.result.isCompleted)
            update.result.await()
        }
        val stale = RuntimeUpdate.Restore(session, 3)
        stale.apply(session.copy()) { error("Unexpected switch") }
        assertTrue(runCatching { stale.result.await() }.isFailure)

        val rejected = RuntimeUpdate.Restore(session, 2)
        val failure = runCatching { rejected.apply(session) { error("Start failed") } }.exceptionOrNull()
        assertEquals("Start failed", failure?.message)
        assertEquals("Start failed", runCatching { rejected.result.await() }.exceptionOrNull()?.message)
    }
}
