package com.autonion.automationcompanion

import com.autonion.automationcompanion.core.age_signals.*
import com.autonion.automationcompanion.core.age_signals.AgeSignalResult.*
import com.autonion.automationcompanion.features.settings.formatAgeRange
import com.autonion.automationcompanion.features.settings.statusText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AgeSignalsRepositoryTest {
    private class Client(
        var mandatory: Boolean = true,
        var access: SharingAccess = SharingAccess.SHARED,
        var change: ChangeApproval? = null
    ) : AgeSignalsClient {
        val calls = mutableListOf<String>()
        var hold: CompletableDeferred<Unit>? = null
        val entered = CompletableDeferred<Unit>()
        var failAt: String? = null
        private fun call(step: String) {
            calls.add(step)
            if (step == failAt) error("private details")
        }

        override suspend fun mandatorySharing(): Boolean {
            call("features")
            entered.complete(Unit)
            hold?.await()
            return mandatory
        }

        override suspend fun requestAccess(): SharingAccess {
            call("access")
            return access
        }

        override suspend fun readSignals(mandatory: Boolean): Shared {
            call("signals")
            return Shared(mandatory, 13, 15, AgeRangeSource.TIER_B, change)
        }
    }

    private val repo = AgeSignalsRepository()
    private val current get() = repo.ageSignalState.value

    @Test fun optionalCheckCannotPromptOnLaunchOrRetry() = runBlocking {
        val play = Client(mandatory = false)
        repo.refresh(AgeCheck.FOREGROUND) { play }
        repo.refresh(AgeCheck.RETRY) { play }
        assertEquals(listOf("features", "features"), play.calls)
        assertEquals(AgeSignalResult.Optional, current.result)
        assertFalse(current.restricted)
        repo.refresh(AgeCheck.REQUEST_SHARING) { play }
        assertEquals(listOf("features", "access", "signals"), play.calls.takeLast(3))
        assertFalse((current.result as Shared).mandatory)
    }

    @Test fun mandatoryQueriesAccessFirstAndNeverClaimsAnAgeIsVerified() = runBlocking {
        val client = Client()
        repo.refresh(AgeCheck.FOREGROUND) { client }
        assertEquals(listOf("features", "access", "signals"), client.calls)
        assertTrue((current.result as Shared).mandatory)
        assertEquals("Age sharing active", statusText(current.result).first)
        assertFalse(current.restricted)
    }

    @Test fun accessRefusedOrVerificationNeededNeverFetchesAgeOrCreatesAParentalBlock() = runBlocking {
        for ((access, expected) in mapOf(
            SharingAccess.NOT_SHARED to NotShared,
            SharingAccess.VERIFICATION_REQUIRED to VerificationRequired,
            SharingAccess.UNKNOWN to Unavailable(Reason.TEMPORARY)
        )) {
            val play = Client(access = access)
            repo.refresh(AgeCheck.FOREGROUND) { play }
            assertEquals(expected, current.result)
            assertFalse(current.restricted)
            assertEquals(listOf("features", "access"), play.calls)
        }
    }

    @Test fun optionalRefusalNeverTriggersAnAutomaticSecondPrompt() = runBlocking {
        val play = Client(mandatory = false, access = SharingAccess.NOT_SHARED)
        repo.refresh(AgeCheck.REQUEST_SHARING) { play }
        assertEquals(NotShared, current.result)
        repo.refresh(AgeCheck.FOREGROUND) { play }
        assertEquals(NotShared, current.result)
        assertEquals(listOf("features", "access", "features"), play.calls)
        assertFalse(current.restricted)
    }

    @Test fun returningFromConsentPreservesResultUntilLeavingTheActivity() = runBlocking {
        val play = Client(mandatory = false)
        repo.refresh(AgeCheck.REQUEST_SHARING) { play }
        repo.refresh(AgeCheck.FOREGROUND) { play }
        assertTrue(current.result is Shared)
        assertEquals(1, play.calls.count { it == "access" })
        repo.forgetDetails()
        repo.refresh(AgeCheck.FOREGROUND) { play }
        assertEquals(AgeSignalResult.Optional, current.result)
    }

    @Test fun changeApprovalIsIndependentOfAgeAndCanBeUpdated() = runBlocking {
        val play = Client()
        for (decision in listOf(null, ChangeApproval.PENDING, ChangeApproval.DECLINED, ChangeApproval.APPROVED)) {
            play.change = decision
            repo.refresh(AgeCheck.RETRY) { play }
            assertEquals(decision, (current.result as Shared).change)
            assertEquals(decision == ChangeApproval.DECLINED, current.restricted)
        }
    }

    @Test fun onlyARecentDeclineCanSurviveAConnectionFailure() = runBlocking {
        var clock = 10_000L
        var persisted: Long? = null
        val local = AgeSignalsRepository(now = { clock }) { persisted = it }
        local.refresh(AgeCheck.FOREGROUND) { Client(change = ChangeApproval.DECLINED) }
        assertEquals(clock, persisted)
        val restart = AgeSignalsRepository({ clock }, persisted) { persisted = it }
        assertTrue(restart.ageSignalState.value.restricted)
        assertEquals(NotChecked, restart.ageSignalState.value.result)
        clock += 1000
        restart.refresh(AgeCheck.FOREGROUND) { error("offline") }
        assertTrue(restart.ageSignalState.value.restricted)
        assertEquals(10_000L, persisted)
        clock += AgeSignalsRepository.DECLINE_LIFETIME_MS
        restart.refresh(AgeCheck.RETRY) { error("offline") }
        assertFalse(restart.ageSignalState.value.restricted)
        assertNull(persisted)
    }

    @Test fun expiredAndFutureCacheEntriesAreDiscardedBeforeFirstFrame() {
        val time = AgeSignalsRepository.DECLINE_LIFETIME_MS + 1
        for (stamp in listOf(0L, 1L, -2L, time + 1)) {
            var persisted: Long? = stamp
            val local = AgeSignalsRepository({ time }, stamp) { persisted = it }
            assertFalse(local.ageSignalState.value.restricted)
            assertNull(persisted)
        }
    }

    @Test fun approvalClearsTheDeclineAcrossRestarts() = runBlocking {
        var persisted: Long? = 5000L
        val repo = AgeSignalsRepository({ 7000L }, persisted) { persisted = it }
        repo.refresh(AgeCheck.RETRY) { Client(change = ChangeApproval.APPROVED) }
        assertNull(persisted)
        assertFalse(repo.ageSignalState.value.restricted)
    }

    @Test fun errorsAtAnyStageClearAgeDetailsAndNeverLogTheRawFailureInState() = runBlocking {
        for (stage in listOf("features", "access", "signals")) {
            repo.refresh(AgeCheck.FOREGROUND) { Client() }
            val client = Client().apply { failAt = stage }
            repo.refresh(AgeCheck.FOREGROUND) { client }
            assertEquals(stage, client.calls.last())
            assertEquals(Unavailable(Reason.TEMPORARY), current.result)
            assertFalse(current.toString().contains("private details"))
            assertFalse(current.refreshing)
        }
    }

    @Test fun sideloadDoesNotNeedAPlayClient() = runBlocking {
        repo.refresh(AgeCheck.FOREGROUND) { null }
        assertEquals(Unavailable(Reason.NOT_PLAY_INSTALL), current.result)
        assertFalse(current.restricted)
    }

    @Test fun backgroundingDropsTheDetailsWithoutDiscardingRestriction() = runBlocking {
        repo.refresh(AgeCheck.FOREGROUND) { Client(change = ChangeApproval.DECLINED) }
        assertFalse(current.toString().contains("13"))
        assertFalse(current.toString().contains("TIER_B"))
        repo.forgetDetails()
        assertTrue(current.restricted)
        assertEquals(NotChecked, current.result)
    }

    @Test fun concurrentRequestsCoalesceAndCancellationDoesNotBecomeAnError() = runBlocking {
        val play = Client().apply { hold = CompletableDeferred() }
        val first = launch { repo.refresh(AgeCheck.RETRY) { play } }
        play.entered.await()
        assertTrue(current.refreshing)
        repo.refresh(AgeCheck.REQUEST_SHARING) { play }
        assertEquals(listOf("features"), play.calls)
        first.cancelAndJoin()
        assertEquals(NotChecked, current.result)
        assertFalse(current.refreshing)
        repo.refresh(AgeCheck.RETRY) { Client() }
        assertTrue(current.result is Shared)
    }

    @Test fun formatsCustomAndOpenEndedRangesWithoutGuessingMissingBounds() {
        assertEquals("18+", formatAgeRange(18, null))
        assertEquals("15+", formatAgeRange(15, null))
        assertEquals("0–12", formatAgeRange(0, 12))
        assertEquals("Not provided", formatAgeRange(null, null))
        assertEquals("Not provided", formatAgeRange(15, 12))
    }
}
