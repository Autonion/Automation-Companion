package com.autonion.automationcompanion

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.cross_device_automation.domain.EnrichedEvent
import com.autonion.automationcompanion.features.cross_device_automation.domain.RawEvent
import com.autonion.automationcompanion.features.cross_device_automation.event_pipeline.EventBus
import com.autonion.automationcompanion.features.cross_device_automation.event_pipeline.EventEnricher
import com.autonion.automationcompanion.features.cross_device_automation.event_pipeline.EventPipeline
import com.autonion.automationcompanion.features.cross_device_automation.tagging.TaggingSystem
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CrossDeviceEventPipelineTest {
    @Test fun aLocalEventWithNoTagsIsPublishedToRulesOnce() = runBlocking {
        val event = RawEvent(id = UUID.randomUUID().toString(), type = "system.battery.changed",
            sourceDeviceId = "local", payload = mapOf("level" to "70"))
        val (published, broadcasts) = collectEvents(event)
        assertEquals(listOf(event), published.filterIsInstance<RawEvent>())
        assertEquals(1, published.filterIsInstance<EnrichedEvent>().size)
        assertEquals(emptySet<String>(), published.filterIsInstance<EnrichedEvent>().single().detectedTags)
        assertEquals(listOf(event), broadcasts)
    }

    @Test fun remoteBrowserEventIsPublishedOnceWithFinalMetadataAndTags() = runBlocking {
        val event = RawEvent(id = UUID.randomUUID().toString(), type = "browser.url_changed",
            sourceDeviceId = "fixture-desktop", payload = mapOf("url" to "https://www.github.com/example"))
        val (published, broadcasts) = collectEvents(event)
        assertEquals(listOf(event), published.filterIsInstance<RawEvent>())
        val enriched = published.filterIsInstance<EnrichedEvent>()
        assertEquals(1, enriched.size)
        assertEquals(mapOf("domain" to "github.com"), enriched.single().metadata)
        assertEquals(setOf("coding"), enriched.single().detectedTags)
        assertEquals(emptyList<RawEvent>(), broadcasts)
    }

    private suspend fun collectEvents(event: RawEvent): Pair<List<Any>, List<RawEvent>> =
        kotlinx.coroutines.coroutineScope {
            val published = mutableListOf<Any>()
            val broadcasts = mutableListOf<RawEvent>()
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                EventBus.events.collect { value ->
                    if (value == event || value is EnrichedEvent && value.originalEvent == event) published.add(value)
                }
            }
            try {
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                EventPipeline(context, EventEnricher(), TaggingSystem()) { broadcasts.add(it) }
                    .onEventReceived(event)
                // The collector shares this coroutine's dispatcher; let it drain the buffered events.
                yield()
                published.toList() to broadcasts.toList()
            } finally { collector.cancelAndJoin() }
        }
}
