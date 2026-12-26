package com.tikara.moonveil.core.diagnostics

import com.tikara.moonveil.core.config.ConfigIssue
import com.tikara.moonveil.core.config.ConfigValidationResult
import com.tikara.moonveil.core.generator.UnsupportedCapabilityException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class OperationReportTest {
    @Test
    fun failingFieldIsPreservedWithoutExportingItsValue() = runBlocking {
        val issue = ConfigIssue("nodes[0].credential", "sensitive value")
        val rejected = UnsupportedCapabilityException(listOf(issue))
        val failure = runCatching {
            OperationReport.record("generation") {
                it.stage = "compile"
                throw rejected
            }
        }
        assertSame(rejected, failure.exceptionOrNull())
        val result = OperationReport.snapshot().getJSONObject("generation")
        assertEquals("compile", result.getString("stage"))
        assertEquals("failed", result.getString("outcome"))
        assertEquals(issue.path, result.getJSONArray("fields").getString(0))
        assertFalse(result.toString().contains("sensitive value"))

        val invalid = runCatching {
            OperationReport.record("validation") {
                it.stage = "model"
                ConfigValidationResult(List(30) { issue }).requireValid()
            }
        }
        assertTrue(invalid.isFailure)
        val validation = OperationReport.snapshot().getJSONObject("validation")
        assertEquals(30, validation.getInt("issueCount"))
        assertEquals(20, validation.getJSONArray("fields").length())
    }

    @Test
    fun outcomesStayIndependentAndCancellationPropagates() = runBlocking {
        val cancelled = CancellationException()
        val result = runCatching { OperationReport.record("restore") { throw cancelled } }
        assertSame(cancelled, result.exceptionOrNull())
        OperationReport.record("migration") { it.partial = true }
        val snapshot = OperationReport.snapshot()
        assertEquals("cancelled", snapshot.getJSONObject("restore").getString("outcome"))
        assertEquals("partial", snapshot.getJSONObject("migration").getString("outcome"))
        assertEquals(42, OperationReport.record("migration") { 42 })
        assertEquals("success", OperationReport.snapshot().getJSONObject("migration").getString("outcome"))
        assertEquals("partial", snapshot.getJSONObject("migration").getString("outcome"))
    }
}
