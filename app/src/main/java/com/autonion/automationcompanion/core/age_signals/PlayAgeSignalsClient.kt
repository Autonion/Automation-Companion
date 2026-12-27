package com.autonion.automationcompanion.core.age_signals

import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import android.os.Build
import com.autonion.automationcompanion.core.age_signals.AgeSignalResult.Reason
import com.google.android.play.agesignals.AgeSignalsAccessRequest
import com.google.android.play.agesignals.AgeSignalsException
import com.google.android.play.agesignals.AgeSignalsManager
import com.google.android.play.agesignals.AgeSignalsManagerFactory
import com.google.android.play.agesignals.AgeSignalsRequest
import com.google.android.play.agesignals.ApplicableAgeFeaturesRequest
import com.google.android.play.agesignals.model.AgeRangeSource as PlaySource
import com.google.android.play.agesignals.model.AgeSignalsErrorCode as Code
import com.google.android.play.agesignals.model.AgeSignalsStatus
import com.google.android.play.agesignals.model.ApplicableAgeFeature
import com.google.android.play.agesignals.model.SignificantChangeStatus
import kotlinx.coroutines.tasks.await

internal class PlayAgeSignalsClient(
    private val activity: ComponentActivity,
    private val manager: AgeSignalsManager
) : AgeSignalsClient {
    override suspend fun mandatorySharing(): Boolean {
        val features = manager.getApplicableAgeFeatures(ApplicableAgeFeaturesRequest.builder().build())
            .await().features()
        return ApplicableAgeFeature.MANDATORY_SHARING in features
    }

    override suspend fun requestAccess(): SharingAccess {
        if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || activity.isFinishing) {
            return SharingAccess.UNKNOWN
        }
        val request = AgeSignalsAccessRequest.builder().setActivity(activity).build()
        return when (manager.requestAgeSignalsAccess(request).await().ageSignalsStatus()) {
            AgeSignalsStatus.SHARED -> SharingAccess.SHARED
            AgeSignalsStatus.NOT_SHARED -> SharingAccess.NOT_SHARED
            AgeSignalsStatus.VERIFICATION_REQUIRED -> SharingAccess.VERIFICATION_REQUIRED
            else -> SharingAccess.UNKNOWN
        }
    }

    override suspend fun readSignals(mandatory: Boolean): AgeSignalResult.Shared {
        val result = manager.checkAgeSignals(AgeSignalsRequest.builder().build()).await()
        // Play uses a null upper bound for open-ended ranges, including 18+.
        return AgeSignalResult.Shared(
            mandatory = mandatory,
            lower = result.ageLower(),
            upper = result.ageUpper(),
            source = when (result.ageRangeSource()) {
                PlaySource.TIER_A -> AgeRangeSource.TIER_A
                PlaySource.TIER_B -> AgeRangeSource.TIER_B
                PlaySource.TIER_C -> AgeRangeSource.TIER_C
                PlaySource.TIER_D -> AgeRangeSource.TIER_D
                else -> null
            },
            change = when (result.significantChangeStatus()) {
                SignificantChangeStatus.APPROVED -> ChangeApproval.APPROVED
                SignificantChangeStatus.PENDING -> ChangeApproval.PENDING
                SignificantChangeStatus.DECLINED -> ChangeApproval.DECLINED
                else -> null
            }
        )
    }

    companion object {
        /** Only installations managed by Google Play can use this API. */
        @Suppress("DEPRECATION")
        fun forActivity(activity: ComponentActivity): PlayAgeSignalsClient? {
            val pm = activity.packageManager
            val installer = if (Build.VERSION.SDK_INT >= 30) {
                pm.getInstallSourceInfo(activity.packageName).installingPackageName
            } else {
                pm.getInstallerPackageName(activity.packageName)
            }
            if (installer != "com.android.vending") return null
            return PlayAgeSignalsClient(activity, AgeSignalsManagerFactory.create(activity.applicationContext))
        }
    }
}

internal fun AgeSignalsException.reason(): Reason = when (errorCode) {
    Code.DEVICE_NOT_SUPPORTED -> Reason.DEVICE_UNSUPPORTED
    Code.APP_NOT_OWNED -> Reason.NOT_PLAY_INSTALL
    Code.API_NOT_AVAILABLE, Code.PLAY_STORE_NOT_FOUND, Code.PLAY_STORE_VERSION_OUTDATED,
    Code.CANNOT_BIND_TO_SERVICE -> Reason.PLAY_UNAVAILABLE
    Code.PLAY_SERVICES_NOT_FOUND, Code.PLAY_SERVICES_VERSION_OUTDATED -> Reason.SERVICES_UNAVAILABLE
    Code.SDK_VERSION_OUTDATED -> Reason.UPDATE_APP
    Code.NETWORK_ERROR -> Reason.NETWORK
    else -> Reason.TEMPORARY
}
