package com.autonion.automationcompanion

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsPickerSessionContract
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.intent.IntentStubberRegistry
import com.autonion.automationcompanion.automation.actions.models.ConfiguredAction
import com.autonion.automationcompanion.automation.actions.ui.SmsActionConfig
import com.autonion.automationcompanion.automation.actions.ui.pickPhoneIntent
import com.autonion.automationcompanion.automation.actions.ui.readPickedNumbers
import com.autonion.automationcompanion.features.system_context_automation.location.ui.LocationSelection
import com.autonion.automationcompanion.features.system_context_automation.location.ui.SlotConfigActivity
import com.autonion.automationcompanion.features.system_context_automation.wifi.ui.WiFiConfigActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class PhaseADeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)

    @Test fun permissionScopeAndSystemPicker() {
        val requested = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty()
        assertFalse(Manifest.permission.READ_CONTACTS in requested)
        assertTrue(Manifest.permission.SEND_SMS in requested)
        assertTrue("android.permission.USE_LOCATION_BUTTON" in requested)
        val intent = pickPhoneIntent()
        if (Build.VERSION.SDK_INT >= 37) {
            assertEquals(ContactsPickerSessionContract.ACTION_PICK_CONTACTS, intent.action)
            assertTrue(intent.getBooleanExtra(Intent.EXTRA_USE_SYSTEM_CONTACTS_PICKER, false))
            assertEquals(listOf(Phone.CONTENT_ITEM_TYPE), intent.getStringArrayListExtra(
                ContactsPickerSessionContract.EXTRA_PICK_CONTACTS_REQUESTED_DATA_FIELDS))
        } else {
            assertEquals(Intent.ACTION_PICK, intent.action)
            assertEquals(Phone.CONTENT_URI, intent.data)
        }
        assertTrue(readPickedNumbers(app.contentResolver, Uri.parse("file:///invalid")).isEmpty())
    }

    @Test fun populatedEditorOpensBareMapAndAcceptsNewSelection() {
        ActivityScenario.launch(SlotConfigActivity::class.java).use { scenario ->
            node("Pick from Map")
            enter(nodes().first { it.isEditable }, "12.345")
            enter(nodes().filter { it.isEditable }[1], "-67.89")
            val opened = AtomicReference<Intent>()
            IntentStubberRegistry.load { intent ->
                opened.set(Intent(intent))
                Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
            try {
                click("Pick from Map")
                node(LocationSelection.MAP_HOST)
                assertNull(opened.get())
                click("Open map")
                waitUntil { opened.get() != null }
                val request = opened.get()
                assertEquals(Intent.ACTION_VIEW, request.action)
                assertEquals("https://geo-radius-picker.vercel.app/", request.dataString)
                assertTrue(request.extras?.isEmpty != false)
                assertNull(request.clipData)
            } finally {
                IntentStubberRegistry.reset()
            }
            node("12.345")
            node("-67.89")
            fun returnSelection(values: String) = scenario.onActivity {
                inst.callActivityOnNewIntent(it, Intent(Intent.ACTION_VIEW, Uri.parse("myapp://location-picker?$values")))
            }
            returnSelection("lat=-4.5&lng=88.125&radius=475")
            node("-4.5")
            node("88.125")
            returnSelection("lat=91&lng=12&radius=900")
            scenario.recreate()
            node("-4.5")
            node("88.125")
            scenario.onActivity {
                val draft = Bundle()
                inst.callActivityOnSaveInstanceState(it, draft)
                assertEquals(475, draft.getInt("radius"))
            }
        }
    }

    @Test fun manualPositionSurvivesRecreationAndMapCancellation() {
        ActivityScenario.launch(SlotConfigActivity::class.java).use { scenario ->
            node("Pick from Map")
            val fields = nodes().filter { it.isEditable }
            assertTrue(fields.size >= 2)
            assertTrue(fields.take(2).all { it.text.isNullOrBlank() || it.text.toString() in listOf("Latitude", "Longitude") })
            enter(fields[0], "12.345")
            enter(nodes().filter { it.isEditable }[1], "-67.89")
            scenario.recreate()
            node("12.345")
            node("-67.89")
            click("Pick from Map")
            node(LocationSelection.MAP_HOST)
            node("without sending your coordinates or radius")
            node("asks your browser for your location")
            node("Search Address")
            click("Cancel")
            node("12.345")
            node("-67.89")
        }
    }

    @Test fun wifiEditorAllowsBlankNameWithoutPrompt() {
        ActivityScenario.launch(WiFiConfigActivity::class.java).use { scenario ->
            node("Any Wi-Fi. No location access needed.")
            enter(nodes().first { it.isEditable }, "PhaseA-Example")
            node("Match this exact name")
            scenario.recreate()
            node("PhaseA-Example")
            enter(nodes().first { it.isEditable }, "")
            node("Any Wi-Fi. No location access needed.")
        }
    }

    @Test fun pickingAndCancellingPreservesTypedRecipient() {
        ActivityScenario.launch(WiFiConfigActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    var sms by rememberSaveable { mutableStateOf(ConfiguredAction.SendSms("Test", "2025550100")) }
                    SmsActionConfig(sms) { sms = it }
                }
            }
            val seeded = InstrumentationRegistry.getArguments().getString("phaseAIsolated") == "yes" &&
                Build.MODEL.contains("sdk", ignoreCase = true) && Build.HARDWARE in listOf("ranchu", "goldfish")
            click("Add from contacts")
            if (seeded) node("PhaseATest")
            else waitUntil { ui.rootInActiveWindow?.packageName?.let { it != app.packageName } == true }
            ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            node("2025550100")
            // Selecting a number is opt-in and limited to the disposable seeded emulator.
            if (seeded) {
                click("Add from contacts")
                if (Build.VERSION.SDK_INT >= 37) {
                    click("PhaseATest")
                    click("2025550102")
                    val confirm = listOf("Share", "Add", "Confirm", "Done", "Select", "Allow", "Continue")
                    waitUntil { nodes().any { node ->
                        val label = node.text?.toString().orEmpty()
                        label.contains("2025550100;") || confirm.any { label.startsWith(it, ignoreCase = true) }
                    } }
                    if (ui.rootInActiveWindow?.packageName == "com.android.contactspicker") {
                        nodes().firstOrNull { node -> confirm.any { node.text?.startsWith(it, true) == true } }
                            ?.let { click(it.text.toString()) }
                    }
                } else {
                    click("2025550102")
                }
                node("2025550100;2025550102")
            }
        }
    }

    private fun nodes(): List<AccessibilityNodeInfo> = buildList {
        fun visit(node: AccessibilityNodeInfo) {
            add(node)
            for (index in 0 until node.childCount) node.getChild(index)?.let { visit(it) }
        }
        ui.rootInActiveWindow?.let { visit(it) }
    }

    private fun waitUntil(test: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + 20_000
        while (!test()) {
            check(SystemClock.elapsedRealtime() < until) { "UI timeout in ${ui.rootInActiveWindow?.packageName}" }
            SystemClock.sleep(200)
        }
    }

    private fun node(label: String): AccessibilityNodeInfo {
        var result: AccessibilityNodeInfo? = null
        waitUntil {
            result = nodes().firstOrNull { it.text?.contains(label, ignoreCase = true) == true }
            result != null
        }
        return requireNotNull(result)
    }

    private fun click(label: String) {
        val target = generateSequence(node(label)) { it.parent }.first { it.isClickable }
        assertTrue(target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun enter(field: AccessibilityNodeInfo, value: String) {
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
        inst.waitForIdleSync()
    }
}
