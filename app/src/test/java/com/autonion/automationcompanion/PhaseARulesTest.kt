package com.autonion.automationcompanion

import com.autonion.automationcompanion.automation.actions.builders.ActionBuilder
import com.autonion.automationcompanion.automation.actions.models.AutomationAction
import com.autonion.automationcompanion.automation.actions.models.ConfiguredAction
import com.autonion.automationcompanion.automation.actions.models.SmsRecipients
import com.autonion.automationcompanion.features.system_context_automation.location.data.models.Slot
import com.autonion.automationcompanion.features.system_context_automation.location.ui.LocationSelection
import com.autonion.automationcompanion.features.system_context_automation.shared.models.TriggerConfig
import com.autonion.automationcompanion.features.system_context_automation.shared.models.TriggerConfig.WiFi
import com.autonion.automationcompanion.features.system_context_automation.shared.models.TriggerConfig.WiFi.ConnectionState.CONNECTED
import com.autonion.automationcompanion.features.system_context_automation.shared.models.TriggerConfig.WiFi.ConnectionState.DISCONNECTED
import com.autonion.automationcompanion.features.system_context_automation.wifi.engine.WifiConnections
import com.autonion.automationcompanion.features.system_context_automation.wifi.engine.needsNetworkName
import com.autonion.automationcompanion.features.system_context_automation.wifi.engine.wifiRule
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PhaseARulesTest {
    @Test fun manualAndPickedNumbersPreserveOrderAndLegacyStorage() {
        val original = "+1 (202) 555-0100;020 0000 0000"
        assertEquals(original, SmsRecipients.append(original, "+12025550100"))
        assertEquals(original, SmsRecipients.append(original, "invalid"))
        val edited = SmsRecipients.append(original, "+1 202-555-0101")
        val sms = ConfiguredAction.SendSms("Test", edited)
        assertEquals(listOf(AutomationAction.SendSms("Test", "+12025550100;02000000000;+12025550101")),
            ActionBuilder.buildActions(listOf(sms)))
        assertEquals("123;456", SmsRecipients.encode("123; 456;123;"))
    }

    @Test fun invalidRecipientsCannotSilentlyDisappearFromMixedActions() {
        val valid = ConfiguredAction.SendSms("Test", "123")
        for (text in listOf("", ";", "+", "12+34", "123;bad", "*123#", "123;---")) {
            val sms = valid.copy(contactsCsv = text)
            assertFalse(ActionBuilder.isValid(sms))
            assertFalse(ActionBuilder.hasAnyValidAction(listOf(valid, sms)))
        }
        assertFalse(ActionBuilder.isValid(valid.copy(message = " ")))
    }

    @Test fun onlyValidCoordinatePairsCanLeaveTheEditor() {
        assertTrue(LocationSelection.valid("-90", "180"))
        assertTrue(LocationSelection.valid("90", "-180"))
        assertTrue(LocationSelection.valid("0", "0"))
        for (lat in listOf("NaN", "", "Infinity", "-90.0001", "91", "12&lng=20")) {
            assertFalse(LocationSelection.valid(lat, "0"))
        }
        assertFalse(LocationSelection.valid("0", "180.001"))
        assertFalse(LocationSelection.valid("0", ""))
    }

    @Test fun savedRuleDistinguishesNamedAndGenericWifi() {
        val slot = Slot(triggerType = "WIFI", actions = emptyList())
        for (ssid in listOf(null, "", " ", "Test")) {
            val rule = WiFi(DISCONNECTED, ssid)
            val json = Json.encodeToString(TriggerConfig.serializer(), rule)
            val loaded = requireNotNull(slot.copy(triggerConfigJson = json).wifiRule())
            assertEquals(rule, loaded)
            assertEquals(ssid == "Test", loaded.needsNetworkName)
        }
        assertNull(slot.copy(triggerConfigJson = "{").wifiRule())
    }

    @Test fun genericEventsAndDeniedAccessNeverMatchANamedRule() {
        for (name in listOf(null, "", " ", "<unknown ssid>", "\"<unknown ssid>\"", "0x")) {
            val wifi = WifiConnections<Int>()
            val up = wifi.update(1, true) { name }!!
            assertTrue(up.matches(WiFi(CONNECTED)))
            assertFalse(up.matches(WiFi(CONNECTED, "Home")))
            assertFalse(up.matches(WiFi(DISCONNECTED)))
            val down = wifi.update(1, false) { error("Do not read a new name on loss") }!!
            assertTrue(down.matches(WiFi(DISCONNECTED)))
            assertFalse(down.matches(WiFi(DISCONNECTED, "Home")))
        }
        val wifi = WifiConnections<Int>()
        assertTrue(wifi.update(1, true, null)!!.matches(WiFi(CONNECTED)))
        assertTrue(wifi.update(1, false, null)!!.matches(WiFi(DISCONNECTED)))
    }

    @Test fun wifiSwitchUsesTheNameOfTheLostNetworkWithoutDoubleFiring() {
        val wifi = WifiConnections<Int>()
        val home = wifi.update(1, true) { "\"Home\"" }!!
        assertTrue(home.matches(WiFi(CONNECTED, "Home")))
        assertFalse(home.matches(WiFi(CONNECTED, "home")))
        assertNull(wifi.update(1, true) { error("Duplicate") })
        assertFalse(wifi.update(2, true) { "Office" }!!.matches(WiFi(CONNECTED)))
        val away = wifi.update(1, false) { error("Already lost") }!!
        assertTrue(away.matches(WiFi(DISCONNECTED, "Home")))
        assertFalse(away.matches(WiFi(DISCONNECTED, "Office")))
        assertFalse(away.matches(WiFi(DISCONNECTED)))
        assertNull(wifi.update(1, false, null))
        assertTrue(wifi.update(2, false, null)!!.matches(WiFi(DISCONNECTED)))
    }

    @Test fun addingNamedRuleMidConnectionWorksAndRevocationClearsNames() {
        val wifi = WifiConnections<Int>()
        wifi.update(1, true, null)
        wifi.refresh { "Home" }
        assertTrue(wifi.update(1, false) { error("Already lost") }!!.matches(WiFi(DISCONNECTED, "Home")))
        wifi.update(1, true) { "Home" }
        wifi.refresh(null)
        assertNull(wifi.update(1, false) { "Home" }!!.name)
        wifi.update(1, true) { "Home" }
        assertNull(wifi.update(1, false, null)!!.name)
    }
}
