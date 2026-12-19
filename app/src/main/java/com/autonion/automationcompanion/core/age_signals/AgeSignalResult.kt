package com.autonion.automationcompanion.core.age_signals

/** No Play exceptions, identifiers or SDK objects are exposed to the UI. */
internal sealed interface AgeSignalResult {
    data object NotChecked : AgeSignalResult
    data object Optional : AgeSignalResult
    data object NotShared : AgeSignalResult
    data object VerificationRequired : AgeSignalResult
    data class Unavailable(val reason: Reason) : AgeSignalResult

    data class Shared(
        val mandatory: Boolean,
        val lower: Int?,
        val upper: Int?,
        val source: AgeRangeSource?,
        val change: ChangeApproval?
    ) : AgeSignalResult {
        // Avoid leaking age or supervision information in diagnostic state dumps.
        override fun toString() = "Shared"
    }

    enum class Reason {
        DEVICE_UNSUPPORTED, PLAY_UNAVAILABLE, SERVICES_UNAVAILABLE, NOT_PLAY_INSTALL,
        UPDATE_APP, NETWORK, TEMPORARY
    }
}

internal enum class AgeRangeSource { TIER_A, TIER_B, TIER_C, TIER_D }
internal enum class ChangeApproval { APPROVED, PENDING, DECLINED }

internal data class AgeSignalState(
    val result: AgeSignalResult = AgeSignalResult.NotChecked,
    val refreshing: Boolean = false,
    val restricted: Boolean = false
)

internal enum class SharingAccess { SHARED, NOT_SHARED, VERIFICATION_REQUIRED, UNKNOWN }

/** One client per request. The process-wide repository never holds an Activity. */
internal interface AgeSignalsClient {
    suspend fun mandatorySharing(): Boolean
    suspend fun requestAccess(): SharingAccess
    suspend fun readSignals(mandatory: Boolean): AgeSignalResult.Shared
}
