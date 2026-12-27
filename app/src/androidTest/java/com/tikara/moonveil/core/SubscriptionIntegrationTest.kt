package com.tikara.moonveil.core

import androidx.test.platform.app.InstrumentationRegistry
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigRepository
import com.tikara.moonveil.core.config.ConfigSource
import com.tikara.moonveil.core.model.CoreType
import com.tikara.moonveil.core.profile.ProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SubscriptionIntegrationTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val subscriptions = ProfileRepository(app)
    private val configs = ConfigRepository(app)
    @get:Rule val files = TemporaryFolder(app.cacheDir)

    @Test
    fun changesAndRepeatedUpdatesPreserveTheLastValidSnapshot() = runBlocking(Dispatchers.IO) {
        val file = files.newFile()
        val document = subscriptions.save(ConfigDocument(name = "Local subscription", targetCore = CoreType.Mihomo,
            source = ConfigSource(file.path)))
        try {
            file.writeText("mixed-port: 17888\nrules: ['MATCH,DIRECT']")
            subscriptions.update(document)
            val saved = requireNotNull(configs.find(document.id))
            assertEquals(file.readText(), configs.raw(saved))
            subscriptions.update(saved)
            assertEquals(saved, configs.find(saved.id))
            file.writeText("{")
            assertTrue(runCatching { subscriptions.update(saved) }.isFailure)
            assertEquals(saved, configs.find(saved.id))
            val renamed = subscriptions.save(saved.copy(name = "Renamed"))
            assertEquals(renamed, subscriptions.profiles.first().single { it.id == document.id })
            assertTrue(runCatching { subscriptions.save(saved) }.isFailure)
        } finally {
            subscriptions.delete(document)
        }
    }
}
