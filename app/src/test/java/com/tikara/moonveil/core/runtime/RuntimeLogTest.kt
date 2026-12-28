package com.tikara.moonveil.core.runtime

import com.tikara.moonveil.core.model.CoreStatistics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RuntimeLogTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun ratesUseElapsedTimeAndRestartAfterACounterReset() {
        val first = TrafficSample(CoreStatistics(upload = 20, download = 10), 500)
        val second = first.next(CoreStatistics(upload = 50, download = 70), 2000)
        assertEquals(20L, second.uploadRate)
        assertEquals(40L, second.downloadRate)
        assertEquals(TrafficSample(CoreStatistics(), 3000), second.next(CoreStatistics(), 3000))
    }

    @Test
    fun recordingsOnlyContainRedactedEventsWithinTheCaptureWindow() {
        RuntimeLog.append("info", "before")
        RuntimeLog.startRecording(temp.root)
        try {
            RuntimeLog.append("info", "fetch https://example.org/private")
            RuntimeLog.append("warning", "password=secret")
            assertEquals(emptyList<java.io.File>(), RuntimeLog.recordings(temp.root))
        } finally {
            RuntimeLog.stopRecording()
        }
        RuntimeLog.append("info", "after")
        val file = RuntimeLog.recordings(temp.root).single()
        assertFalse(file.readText().contains("private"))
        assertFalse(file.readText().contains("secret"))
        assertEquals(listOf("fetch [URL]", "password=[…]"), RuntimeLog.read(file).map { it.message })
    }

    @Test
    fun knownSecretFieldsAndIdentityTextAreMaskedBeforeExport() {
        val raw = """
            Authorization: Bearer sample1
            {"credential":"sample2","name":"local"}
            private-key: sample3
            pre_shared_key = sample4
            controllerSecret: sample5
            secretKey: sample6
            webDavPassword: sample7
            access_token=sample8
            AGE-SECRET-KEY-PQ-1SAMPLE9
            {"headers":{"X-Key":"sample10"}}
        """.trimIndent()
        val safe = RuntimeLog.redact(raw)
        assertFalse(safe.contains("sample", ignoreCase = true))
        assertEquals(raw.lines().size, safe.lines().size)
        assertEquals(safe, RuntimeLog.redact(safe))
    }

    @Test
    fun diagnosticsKeepFieldPathsButOmitPrivateStorageAndSourceLocations() {
        val message = "nodes[1].port · /data/user/0/com.tikara.moonveil/files/raw/file.json · " +
            "https://example.org/profile?key=sample · 01234567-89ab-cdef-0123-456789abcdef"
        assertEquals("nodes[1].port · [路径] · [URL] · [ID]", RuntimeLog.redact(message))
        assertEquals("bypass: enabled", RuntimeLog.redact("bypass: enabled"))
    }
}
