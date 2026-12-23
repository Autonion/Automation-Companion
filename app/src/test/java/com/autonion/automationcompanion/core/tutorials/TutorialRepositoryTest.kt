package com.autonion.automationcompanion.core.tutorials

import com.autonion.automationcompanion.core.tutorials.TutorialRepository.Cache
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import com.autonion.automationcompanion.features.cross_device_automation.AgentVersion

class TutorialRepositoryTest {
    private val earlier = """{"videoId":"-ab_1234567","status":"earlier"}"""
    private val current = """{"videoId":"New_1234567","status":"current"}"""
    private val bundled = document(""""gesture_recording":$earlier,"whats_new":$earlier,"debugger":null""")
    private var cache = Cache(null, 0L)
    private var now = 123_456_789L
    private var connected = true
    private var calls = 0
    private var reply: () -> String? = { document(""""gesture_recording":$current""") }

    private fun document(entries: String) = """{"schemaVersion":1,"tutorials":{$entries}}"""
    private fun repository() = TutorialRepository(
        defaults = { bundled },
        readCache = { cache },
        saveCache = { cache = it },
        online = { connected },
        fetch = { calls++; reply() },
        clock = { now }
    )

    @Test fun localLinksAreReadyBeforeNetworkAndOfflineDoesNotUseTheDailyCheck() {
        connected = false
        val repo = repository()
        repo.refresh()
        assertEquals(TutorialStatus.EARLIER, repo.catalog.value[Tutorial.GESTURE]?.status)
        assertEquals(0, calls)
        assertNull(cache.data)
        connected = true
        reply = {
            assertEquals(TutorialStatus.EARLIER, repo.catalog.value[Tutorial.GESTURE]?.status)
            document(""""gesture_recording":$current""")
        }
        repo.refresh()
        assertEquals(1, calls)
        val video = repo.catalog.value[Tutorial.GESTURE]!!
        assertEquals(TutorialStatus.CURRENT, video.status)
        assertEquals("https://www.youtube.com/watch?v=New_1234567", video.url)
    }

    @Test fun partialUpdateRetainsOtherLinksAndExplicitNullSurvivesRestart() {
        reply = { document(""""gesture_recording":null,"debugger":$current,"other":$earlier""") }
        repository().refresh()
        connected = false
        val restarted = repository()
        restarted.refresh()
        val links = restarted.catalog.value
        assertNull(links[Tutorial.GESTURE])
        assertEquals(TutorialStatus.CURRENT, links[Tutorial.DEBUGGER]?.status)
        assertEquals(TutorialStatus.EARLIER, links[Tutorial.WHATS_NEW]?.status)
        assertFalse(links.encode().contains("other"))
    }

    @Test fun releaseSpecificVideoTakesPrecedenceOnlyForThatRelease() {
        val original = TutorialCatalog.empty.updated(bundled)
        val links = original.updated(document(""""whats_new_1_2_0":$current"""))
        assertEquals(TutorialStatus.EARLIER, original.overview("1.2.0")?.status)
        assertEquals(TutorialStatus.CURRENT, links.overview("1.2.0")?.status)
        assertEquals(TutorialStatus.EARLIER, links.overview("1.2.1")?.status)
        val removed = links.updated(document(""""whats_new_1_2_0":null"""))
        assertEquals(TutorialStatus.EARLIER, removed.overview("1.2.0")?.status)
    }

    @Test fun libraryUsesOneOverviewAndMatchesAssistedRecordingAvailability() {
        val catalog = TutorialCatalog.empty.updated(bundled).updated(document(
            """"whats_new_1_2_0":$current,"record_with_assistance":$earlier,"hardware_remote":null"""
        ))
        val all = catalog.library("1.2.0", assistedRecording = true)
        assertEquals(listOf(Tutorial.WHATS_NEW, Tutorial.GESTURE, Tutorial.RECORD_WITH_ASSISTANCE), all.keys.toList())
        assertEquals(TutorialStatus.CURRENT, all[Tutorial.WHATS_NEW]?.status)
        val legacy = catalog.library("1.2.1", assistedRecording = false)
        assertEquals(listOf(Tutorial.WHATS_NEW, Tutorial.GESTURE), legacy.keys.toList())
        assertEquals(TutorialStatus.EARLIER, legacy[Tutorial.WHATS_NEW]?.status)
    }

    @Test fun publishedChangeRemovalAndRollbackReachTheLibraryOnOneInstall() {
        val repo = repository()
        fun refreshWith(entries: String): Map<Tutorial, TutorialVideo> {
            now += 86_400_000L
            reply = { document(entries) }
            repo.refresh()
            return repo.catalog.value.library("1.2.0", assistedRecording = true)
        }
        val original = refreshWith(""""gesture_recording":$earlier""")
        val updated = refreshWith(""""gesture_recording":$current,"debugger":$earlier""")
        assertEquals("New_1234567", updated[Tutorial.GESTURE]?.videoId)
        assertEquals(TutorialStatus.EARLIER, updated[Tutorial.DEBUGGER]?.status)
        val removed = refreshWith(""""gesture_recording":null,"debugger":null,"whats_new":null""")
        assertTrue(removed.isEmpty())
        val restored = refreshWith(""""gesture_recording":$earlier,"whats_new":$earlier""")
        assertEquals(original, restored)
        assertEquals(4, calls)
    }

    @Test fun dailyLimitIncludesRestartsAndRecoversFromClockRollback() {
        val repo = repository()
        repo.refresh()
        repo.refresh()
        now += 86_399_999L
        val restarted = repository()
        restarted.refresh()
        assertEquals(1, calls)
        now++
        restarted.refresh()
        assertEquals(2, calls)
        now -= 100_000_000L
        restarted.refresh()
        restarted.refresh()
        assertEquals(3, calls)
    }

    @Test fun failedRequestKeepsLastGoodLinksAndDoesNotHammerTheServer() {
        repository().refresh()
        val good = cache.data
        for (failure in listOf(IOException("timeout"), SecurityException("denied"))) {
            now += 86_400_000L
            val count = calls
            reply = { throw failure }
            val repo = repository()
            repo.refresh()
            repository().refresh()
            assertEquals(count + 1, calls)
            assertEquals(good, cache.data)
            assertEquals(TutorialStatus.CURRENT, repo.catalog.value[Tutorial.GESTURE]?.status)
        }
    }

    @Test fun badOrUnrelatedDocumentsCannotReplaceValidLinks() {
        val invalid = listOf(
            "", "<html>", "{}", document(""), document(""""unknown":$current"""),
            bundled.replace("Version\":1", "Version\":2"),
            bundled.replace("earlier", "hidden"),
            bundled.replace("-ab_1234567", "https://example.org/"),
            bundled.replace("-ab_1234567", "1234567890/"),
            bundled.replace("-ab_1234567", "1234567890"),
            document(""""gesture_recording":null,"debugger":{"videoId":"New_1234567"}""")
        )
        repository().refresh()
        val valid = cache.data
        invalid.forEach { bad ->
            now += 86_400_000L
            reply = { bad }
            repository().refresh()
            assertEquals(bad, valid, cache.data)
        }
    }

    @Test fun corruptLocalCopyDoesNotPreventUseOfBundledLinksOrRepair() {
        cache = Cache("invalid", now)
        connected = false
        val repo = repository()
        repo.refresh()
        assertEquals(TutorialStatus.EARLIER, repo.catalog.value[Tutorial.GESTURE]?.status)
        connected = true
        repo.refresh()
        assertEquals(TutorialStatus.CURRENT, repo.catalog.value[Tutorial.GESTURE]?.status)
    }

    @Test fun onlyThePublicJsonEndpointIsRequestedAndOnlySmallJsonResponsesAreAccepted() {
        fun download(code: Int, data: String, mime: String = "application/json; charset=utf-8"): String? {
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                assertEquals("GET", request.method)
                assertEquals("https://autonion.github.io/autonion-config/tutorials-v1.json", request.url.toString())
                assertNull(request.body)
                assertNull(request.header("Authorization"))
                assertNull(request.header("Cookie"))
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("test")
                    .code(code).body(data.toResponseBody(mime.toMediaType())).build()
            }.build()
            return TutorialRepository.download(client)
        }
        assertEquals(bundled, download(200, bundled))
        assertNull(download(200, bundled, "text/html"))
        assertNull(download(200, " ".repeat(32 * 1024 + 1)))
        assertNull(download(302, bundled))
        assertNull(download(404, bundled))
    }

    @Test fun releaseHintIsOptionalValidatedAndCachedWithTutorials() {
        assertNull(TutorialCatalog.empty.updated(bundled).agentLatest)
        fun config(value: String) = bundled.dropLast(1) + ""","agentLatest":$value}"""
        reply = { config("\"2.10.0\"") }
        repository().refresh()
        val restarted = repository()
        restarted.refresh()
        assertEquals("2.10.0", restarted.catalog.value.agentLatest)
        assertEquals(1, calls)
        for (bad in listOf("null", "{}", "45", "\"https://example.org\"", "\"2.4\"", "\"2.1.1-beta\"")) {
            val parsed = restarted.catalog.value.updated(config(bad))
            assertNull(parsed.agentLatest)
            assertNotNull(parsed[Tutorial.GESTURE])
        }
    }

    @Test fun optionalReleasesNeverOverrideCompatibilityWarnings() {
        val version = AgentVersion("2.9.0", "1.2.0", "1.2.0")
        assertNull(version.warning)
        assertFalse(version.available("2.9.0", null))
        assertFalse(version.available("2.8.0", null))
        assertFalse(version.available("2.10.0", "2.10.0"))
        assertTrue(version.available("2.10.1", "2.10.0"))
        val old = AgentVersion("2.0.6", null, "1.2.0")
        assertTrue(old.warning!!.contains("2.1.0"))
        assertFalse(old.available("2.1.0", null))
        assertNotNull(AgentVersion(null, null, "1.2.0").warning)
        assertNotNull(AgentVersion("2.1.0", "1.3.0", "1.2.0").warning)
    }
}
