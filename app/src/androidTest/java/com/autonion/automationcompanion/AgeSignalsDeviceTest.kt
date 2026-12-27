package com.autonion.automationcompanion

import android.app.UiAutomation
import android.content.Context
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.core.age_signals.*
import com.autonion.automationcompanion.core.age_signals.AgeSignalResult.Reason
import com.autonion.automationcompanion.features.settings.AgeComplianceContent
import com.autonion.automationcompanion.features.settings.VerificationNotice
import com.autonion.automationcompanion.features.system_context_automation.wifi.ui.WiFiConfigActivity
import com.autonion.automationcompanion.ui.components.ParentalBlockScreen
import com.autonion.automationcompanion.ui.theme.AppTheme
import com.google.android.play.agesignals.AgeSignalsAccessResult
import com.google.android.play.agesignals.AgeSignalsException
import com.google.android.play.agesignals.AgeSignalsResult
import com.google.android.play.agesignals.ApplicableAgeFeaturesResult
import com.google.android.play.agesignals.model.AgeRangeSource as Source
import com.google.android.play.agesignals.model.AgeSignalsErrorCode as Error
import com.google.android.play.agesignals.model.AgeSignalsStatus as Access
import com.google.android.play.agesignals.model.ApplicableAgeFeature
import com.google.android.play.agesignals.model.SignificantChangeStatus as Change
import com.google.android.play.agesignals.testing.FakeAgeSignalsManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** No Play account, location lookup, real age signals or live parental controls. */
@RunWith(AndroidJUnit4::class)
class AgeSignalsDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val prefs = inst.targetContext.getSharedPreferences("phase_b_test_only", Context.MODE_PRIVATE)

    private fun fake(mandatory: Boolean = true, access: Int = Access.SHARED) =
        FakeAgeSignalsManager().apply {
            val features = if (mandatory) setOf(ApplicableAgeFeature.MANDATORY_SHARING) else emptySet()
            setNextApplicableAgeFeaturesResult(ApplicableAgeFeaturesResult.builder().setFeatures(features).build())
            setNextAgeSignalsAccessResult(AgeSignalsAccessResult.builder().setAgeSignalsStatus(access).build())
        }

    // An editor provides a real Activity for the SDK without starting the launcher's live Play checks.
    private fun withScreen(test: (AgeSignalsRepository, (FakeAgeSignalsManager, AgeCheck) -> Unit) -> Unit) {
        prefs.edit().clear().commit()
        try {
            val repo = AgeSignalsRepository.fromPreferences(prefs)
            ActivityScenario.launch(WiFiConfigActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        AppTheme {
                            val state by repo.ageSignalState.collectAsState()
                            if (state.restricted) ParentalBlockScreen(state, repo)
                            else {
                                AgeComplianceContent(state, {}, {})
                                VerificationNotice(state)
                            }
                        }
                    }
                }
                test(repo) { fake, reason ->
                    lateinit var client: PlayAgeSignalsClient
                    scenario.onActivity { client = PlayAgeSignalsClient(it, fake) }
                    runBlocking { repo.refresh(reason) { client } }
                }
            }
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @Test fun optionalSharingRequiresUserActionAndPreservesOpenEndedRanges() = withScreen { repo, check ->
        check(fake(false), AgeCheck.FOREGROUND)
        assertEquals(AgeSignalResult.Optional, repo.ageSignalState.value.result)
        node("Sharing is optional")
        check(fake(false, Access.NOT_SHARED), AgeCheck.REQUEST_SHARING)
        node("Age range not shared")
        assertFalse(repo.ageSignalState.value.restricted)
        check(fake(false).apply {
            setNextAgeSignalsResult(AgeSignalsResult.builder().build())
        }, AgeCheck.REQUEST_SHARING)
        assertEquals(AgeSignalResult.NotShared, repo.ageSignalState.value.result)
        val play = fake(false).apply {
            setNextAgeSignalsResult(AgeSignalsResult.builder().setAgeRangeSource(Source.TIER_D).setAgeLower(18).build())
        }
        check(play, AgeCheck.REQUEST_SHARING)
        node("18+")
        assertEquals(AgeRangeSource.TIER_D, (repo.ageSignalState.value.result as AgeSignalResult.Shared).source)
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun mandatoryVerificationShowsPlayResolutionAndAllowsLaterRetry() = withScreen { repo, check ->
        check(fake(access = Access.VERIFICATION_REQUIRED), AgeCheck.FOREGROUND)
        assertEquals(AgeSignalResult.VerificationRequired, repo.ageSignalState.value.result)
        node("Verify your age in Google Play")
        val button = generateSequence(node("Later")) { it.parent }.first { it.isClickable }
        assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        node("Verification required")
        assertFalse(repo.ageSignalState.value.restricted)
        check(fake(access = Access.NOT_SHARED), AgeCheck.RETRY)
        node("Age range not shared")
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun supervisedApprovalUpdatesTheScreenAndOnlyDeclineTimeCanPersist() = withScreen { repo, check ->
        fun change(status: Int) = fake().apply {
            setNextAgeSignalsResult(AgeSignalsResult.builder()
                .setAgeRangeSource(Source.TIER_B).setAgeLower(13).setAgeUpper(15)
                .setSignificantChangeStatus(status).setInstallId("synthetic-install").build())
        }
        check(change(Change.PENDING), AgeCheck.FOREGROUND)
        assertEquals(ChangeApproval.PENDING, (repo.ageSignalState.value.result as AgeSignalResult.Shared).change)
        node("Waiting for approval")
        assertFalse(repo.ageSignalState.value.restricted)
        check(change(Change.DECLINED), AgeCheck.RETRY)
        node("Parental approval needed")
        assertEquals(setOf("declined_at"), prefs.all.keys)
        assertTrue(AgeSignalsRepository.fromPreferences(prefs).ageSignalState.value.restricted)
        val outage = fake().apply { setNextAgeSignalsException(AgeSignalsException(Error.NETWORK_ERROR)) }
        check(outage, AgeCheck.RETRY)
        node("previous restriction still applies")
        check(change(Change.APPROVED), AgeCheck.RETRY)
        node("Approved")
        assertTrue(prefs.all.isEmpty())
        assertFalse(AgeSignalsRepository.fromPreferences(prefs).ageSignalState.value.restricted)
    }

    @Test fun playErrorsAreClassifiedAtEveryStep() = withScreen { repo, check ->
        val issues = mapOf(
            Error.DEVICE_NOT_SUPPORTED to Reason.DEVICE_UNSUPPORTED,
            Error.PLAY_STORE_NOT_FOUND to Reason.PLAY_UNAVAILABLE,
            Error.CANNOT_BIND_TO_SERVICE to Reason.PLAY_UNAVAILABLE,
            Error.APP_NOT_OWNED to Reason.NOT_PLAY_INSTALL,
            Error.PLAY_SERVICES_VERSION_OUTDATED to Reason.SERVICES_UNAVAILABLE,
            Error.SDK_VERSION_OUTDATED to Reason.UPDATE_APP
        )
        for ((code, reason) in issues) {
            val client = fake().apply { setNextApplicableAgeFeaturesException(AgeSignalsException(code)) }
            check(client, AgeCheck.FOREGROUND)
            assertEquals(AgeSignalResult.Unavailable(reason), repo.ageSignalState.value.result)
        }
        check(fake().apply {
            setNextRequestAgeSignalsAccessException(AgeSignalsException(Error.NETWORK_ERROR))
        }, AgeCheck.FOREGROUND)
        assertEquals(AgeSignalResult.Unavailable(Reason.NETWORK), repo.ageSignalState.value.result)
        node("Check your internet connection")
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun sideloadedLauncherSkipsPlayChecksAndSurvivesRecreation() {
        val app = inst.targetContext
        org.junit.Assume.assumeTrue(
            android.os.Build.HARDWARE in setOf("ranchu", "goldfish") &&
                android.os.Build.VERSION.SDK_INT >= 30 &&
                app.packageManager.getInstallSourceInfo(app.packageName).installingPackageName != "com.android.vending"
        )
        val repo = AgeSignalsRepository.getInstance(app)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                assertEquals(AgeSignalResult.Unavailable(Reason.NOT_PLAY_INSTALL), repo.ageSignalState.value.result)
            }
            scenario.recreate()
            scenario.onActivity {
                assertFalse(repo.ageSignalState.value.refreshing)
                assertFalse(repo.ageSignalState.value.restricted)
            }
        }
    }

    @Test fun legacyAndMalformedCacheNeverRestoreOldAgeOrDecision() {
        try {
            prefs.edit().clear().putString("install_id", "synthetic").putInt("age_lower", 13)
                .putInt("age_upper", 15).putString("age_range_source", "SUPERVISED")
                .putString("significant_change_status", "DECLINED").putBoolean("has_result", true)
                .putString("declined_at", "bad timestamp").commit()
            val migrated = AgeSignalsRepository.fromPreferences(prefs)
            assertEquals(AgeSignalState(), migrated.ageSignalState.value)
            assertTrue(prefs.all.isEmpty())
        } finally {
            prefs.edit().clear().commit()
        }
    }

    private fun node(label: String): AccessibilityNodeInfo {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.text?.contains(label) == true) return node
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let(::find)?.let { return it }
            }
            return null
        }
        val deadline = SystemClock.elapsedRealtime() + 20_000
        do {
            ui.rootInActiveWindow?.let(::find)?.let { return it }
            SystemClock.sleep(200)
        } while (SystemClock.elapsedRealtime() < deadline)
        error("Missing UI text '$label' in ${ui.rootInActiveWindow?.packageName}")
    }
}
