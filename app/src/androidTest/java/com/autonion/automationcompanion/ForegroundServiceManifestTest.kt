package com.autonion.automationcompanion

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.features.flow_automation.engine.FlowExecutionService
import com.autonion.automationcompanion.features.gesture_recording_playback.overlay.OverlayService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ForegroundServiceManifestTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val pm = app.packageManager

    @Test fun mergedPermissionsKeepUserConsentedCaptureWithoutLegacyGrants() {
        val requested = pm.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty()
        assertTrue(Manifest.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION in requested)
        assertTrue(Manifest.permission.FOREGROUND_SERVICE_SPECIAL_USE in requested)
        assertFalse("android.permission.CAPTURE_VIDEO_OUTPUT" in requested)
        assertFalse(Manifest.permission.FOREGROUND_SERVICE_DATA_SYNC in requested)
        assertFalse(Manifest.permission.READ_PHONE_STATE in requested)
    }

    @Test
    @SdkSuppress(minSdkVersion = 34)
    fun playbackAndGestureServicesExplainTheirSpecialUse() {
        fun verify(service: Class<*>, types: Int) {
            val component = ComponentName(app, service)
            assertEquals(types, pm.getServiceInfo(component, 0).foregroundServiceType)
            val reason = pm.getProperty(PackageManager.PROPERTY_SPECIAL_USE_FGS_SUBTYPE, component).string
            assertTrue(service.name, !reason.isNullOrBlank() && reason != "specialUse")
        }
        val special = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        verify(FlowExecutionService::class.java, special or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        verify(OverlayService::class.java, special)
    }
}
