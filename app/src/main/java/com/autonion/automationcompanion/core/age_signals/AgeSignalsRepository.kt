package com.autonion.automationcompanion.core.age_signals

import android.content.Context
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.autonion.automationcompanion.core.age_signals.AgeSignalResult.Reason
import com.google.android.play.agesignals.AgeSignalsException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout

internal enum class AgeCheck { FOREGROUND, RETRY, REQUEST_SHARING }

/**
 * Play decides applicability for each user. No country, device location or locale is needed.
 * Only an explicit significant-change decline restricts the main UI. A sharing refusal
 * and an app approval revoked by Family Link are separate events.
 */
internal class AgeSignalsRepository(
    private val now: () -> Long = System::currentTimeMillis,
    initialDecline: Long? = null,
    private val saveDecline: (Long?) -> Unit = {}
) {
    private val request = Mutex()
    private var declinedAt = initialDecline?.takeIf { recent(it) }
    private val state = MutableStateFlow(AgeSignalState(restricted = declinedAt != null))
    val ageSignalState = state.asStateFlow()

    init {
        if (initialDecline != declinedAt) saveDecline(null)
    }

    private fun recent(timestamp: Long): Boolean =
        timestamp > 0 && now() - timestamp in 0 until DECLINE_LIFETIME_MS

    fun check(activity: ComponentActivity, reason: AgeCheck) {
        activity.lifecycleScope.launch {
            if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
            refresh(reason) { PlayAgeSignalsClient.forActivity(activity) }
            // Play can finish an in-flight query after this activity has stopped.
            if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) forgetDetails()
        }
    }

    /** Drop all range and source information when the user leaves the main activity. */
    fun forgetDetails() {
        val current = state.value
        if (current.result is AgeSignalResult.Shared) {
            state.value = current.copy(result = AgeSignalResult.NotChecked)
        }
    }

    suspend fun refresh(reason: AgeCheck, client: () -> AgeSignalsClient?) {
        // A Play prompt can resume the Activity while its own request is still completing.
        if (!request.tryLock()) return
        try {
            val previous = state.value
            state.value = previous.copy(refreshing = true)
            val result = try {
                val play = client()
                if (play == null) AgeSignalResult.Unavailable(Reason.NOT_PLAY_INSTALL)
                else query(play, reason, previous.result)
            } catch (_: TimeoutCancellationException) {
                AgeSignalResult.Unavailable(Reason.TEMPORARY)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AgeSignalsException) {
                AgeSignalResult.Unavailable(e.reason())
            } catch (_: Exception) {
                // SDK and package-manager messages can contain identifiers. Never log them.
                AgeSignalResult.Unavailable(Reason.TEMPORARY)
            }

            val nextDecline = when (result) {
                is AgeSignalResult.Shared -> if (result.change == ChangeApproval.DECLINED) now() else null
                is AgeSignalResult.Unavailable -> declinedAt?.takeIf { recent(it) }
                else -> null
            }
            if (declinedAt != nextDecline) {
                declinedAt = nextDecline
                saveDecline(nextDecline)
            }
            state.value = AgeSignalState(result, restricted = nextDecline != null)
        } finally {
            if (state.value.refreshing) state.value = state.value.copy(refreshing = false)
            request.unlock()
        }
    }

    private suspend fun query(
        play: AgeSignalsClient,
        reason: AgeCheck,
        previous: AgeSignalResult
    ): AgeSignalResult {
        val mandatory = withTimeout(QUERY_TIMEOUT_MS) { play.mandatorySharing() }
        if (!mandatory && reason != AgeCheck.REQUEST_SHARING) {
            // Resuming from the consent prompt must not replace the user's response.
            if (reason == AgeCheck.FOREGROUND && (previous == AgeSignalResult.NotShared ||
                    (previous is AgeSignalResult.Shared && !previous.mandatory))) return previous
            return AgeSignalResult.Optional
        }

        // Optional access can display Play's consent UI. Never retry that prompt automatically.
        val access = if (mandatory) withTimeout(QUERY_TIMEOUT_MS) { play.requestAccess() }
            else play.requestAccess()
        return when (access) {
            SharingAccess.SHARED -> {
                val result = withTimeout(QUERY_TIMEOUT_MS) { play.readSignals(mandatory) }
                if (result.lower == null && result.change == null) AgeSignalResult.NotShared else result
            }
            SharingAccess.NOT_SHARED -> AgeSignalResult.NotShared
            SharingAccess.VERIFICATION_REQUIRED -> AgeSignalResult.VerificationRequired
            SharingAccess.UNKNOWN -> AgeSignalResult.Unavailable(Reason.TEMPORARY)
        }
    }

    companion object {
        private const val QUERY_TIMEOUT_MS = 10_000L
        // A failed refresh cannot clear a recent decline or keep an old one indefinitely.
        internal const val DECLINE_LIFETIME_MS = 24L * 60 * 60 * 1000
        private const val DECLINED_AT = "declined_at"
        private var instance: AgeSignalsRepository? = null

        @Synchronized
        fun getInstance(context: Context): AgeSignalsRepository =
            instance ?: fromPreferences(
                context.applicationContext.getSharedPreferences("autonion_age_signals", Context.MODE_PRIVATE)
            ).also { instance = it }

        internal fun fromPreferences(prefs: SharedPreferences): AgeSignalsRepository {
            // 0.0.4 stored ranges, identifiers and untimestamped decisions. Never restore them.
            val old = prefs.all
            val timestamp = old[DECLINED_AT] as? Long
            fun storeOnlyDecline(value: Long?) {
                val edit = prefs.edit().clear()
                if (value != null) edit.putLong(DECLINED_AT, value)
                edit.apply()
            }
            if (old.isNotEmpty() && (old.size > 1 || timestamp == null)) storeOnlyDecline(timestamp)
            return AgeSignalsRepository(initialDecline = timestamp, saveDecline = ::storeOnlyDecline)
        }
    }
}
