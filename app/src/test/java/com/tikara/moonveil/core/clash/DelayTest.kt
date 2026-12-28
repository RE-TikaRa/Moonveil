package com.tikara.moonveil.core.clash

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DelayTest {
    @Test
    fun testsEachNodeOnceWithBoundedConcurrency() = runBlocking {
        val running = AtomicInteger()
        val maximum = AtomicInteger()
        val results = mutableMapOf<String, Long>()
        measureDelays((1..12).map(Int::toString) + "1", { name ->
            val count = running.incrementAndGet()
            maximum.updateAndGet { maxOf(it, count) }
            delay(10)
            running.decrementAndGet()
            name.toLong()
        }) { name, measured -> results[name] = measured }
        assertEquals(12, results.size)
        assertTrue(maximum.get() in 2..4)
        assertEquals(12L, results["12"])
    }

    @Test
    fun failedNodesDoNotDiscardOtherResults() = runBlocking {
        val results = mutableMapOf<String, Long>()
        measureDelays(listOf("failed", "zero", "working"), {
            when (it) {
                "failed" -> throw IOException("timeout")
                "zero" -> 0
                else -> 25
            }
        }) { name, measured -> results[name] = measured }
        assertEquals(mapOf("failed" to -1L, "zero" to -1L, "working" to 25L), results)
    }

    @Test
    fun retryOmitsSuccessfulRemovedAndUntestedNodes() {
        val state = MihomoRuntimeState(tested = mapOf("Alpha" to 25L, "Beta" to -1L, "Removed" to -1L))
        assertEquals(listOf("Beta"), state.failedProxies(setOf("Alpha", "Beta", "Gamma")))
    }

    @Test
    fun cancellationDoesNotPublishUnreachableResults() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val results = mutableListOf<Long>()
        val job = launch {
            measureDelays(listOf("Alpha"), {
                started.complete(Unit)
                awaitCancellation()
            }) { _, measured -> results += measured }
        }
        started.await()
        job.cancelAndJoin()
        assertTrue(results.isEmpty())
    }
}
