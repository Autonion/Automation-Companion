package com.autonion.automationcompanion.features.cross_device_automation.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.autonion.automationcompanion.automation.actions.builders.ActionBuilder
import com.autonion.automationcompanion.automation.actions.models.ConfiguredAction
import com.autonion.automationcompanion.automation.actions.models.SmsRecipients
import com.autonion.automationcompanion.automation.actions.models.RingerMode
import com.autonion.automationcompanion.automation.actions.models.AppActionType
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.cross_device_automation.domain.AutomationRule
import com.autonion.automationcompanion.features.cross_device_automation.domain.RuleAction
import com.autonion.automationcompanion.features.cross_device_automation.domain.RuleCondition
import com.autonion.automationcompanion.features.cross_device_automation.domain.RuleTrigger
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

class DesktopAutomationViewModel(
    private val manager: CrossDeviceAutomationManager
) : ViewModel() {

    // Filter only rules related to browser navigation
    val rules: StateFlow<List<AutomationRule>> = manager.ruleRepository.getAllRules()
        .map { list -> list.filter { it.trigger.eventType == "browser.navigation" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    internal fun save(rule: AutomationRule) {
        viewModelScope.launch {
            manager.ruleRepository.addRule(rule)
            manager.syncRulesToDesktop()
        }
    }

    fun deleteRule(ruleId: String) {
        viewModelScope.launch {
            manager.ruleRepository.deleteRule(ruleId)
            manager.syncRulesToDesktop()
        }
    }
}

internal fun desktopRule(
    existing: AutomationRule?, name: String, category: String, url: String,
    actions: List<ConfiguredAction>, enabled: Boolean
): AutomationRule {
    require(name.isNotBlank() && actions.isNotEmpty() && actions.all(ActionBuilder::isValid))
    require(category in listOf("Meeting", "Social", "Work", "Custom") && (category != "Custom" || url.isNotBlank()))
    val trigger = if (category == "Custom") RuleCondition.PayloadContains("url", url.trim())
        else RuleCondition.PayloadContains("category", category.lowercase())
    val rule = existing ?: AutomationRule(UUID.randomUUID().toString(), name,
        trigger = RuleTrigger("browser.navigation"), actions = emptyList())
    return rule.copy(name = name.trim(), isEnabled = enabled, conditions = listOf(trigger),
        actions = actions.map(::mapConfiguredActionToRuleAction))
}

internal fun RuleAction.toConfiguredAction(): ConfiguredAction? = runCatching {
    val p = parameters
    fun enabled() = p.getValue("enabled").toBooleanStrict()
    when (type) {
        "enable_dnd" -> ConfiguredAction.Dnd(enabled())
        "set_volume" -> ConfiguredAction.Audio(p.getValue("ring_volume").toInt(),
            p.getValue("media_volume").toInt(), p.getValue("alarm_volume").toInt(),
            RingerMode.valueOf(p.getValue("ringer_mode")))
        "set_brightness" -> ConfiguredAction.Brightness(p.getValue("level").toInt())
        "send_sms" -> ConfiguredAction.SendSms(p.getValue("message"), p.getValue("contacts_csv"))
        "launch_app" -> ConfiguredAction.AppAction(p.getValue("package_name"), AppActionType.valueOf(p.getValue("action_type")))
        "set_auto_rotate" -> ConfiguredAction.AutoRotate(enabled())
        "set_screen_timeout" -> when (val duration = p.getValue("duration_ms").toInt()) {
            Int.MAX_VALUE -> ConfiguredAction.KeepScreenAwake(true)
            else -> ConfiguredAction.ScreenTimeout(duration)
        }
        "set_battery_saver" -> ConfiguredAction.BatterySaver(enabled())
        "send_notification" -> ConfiguredAction.NotificationAction(p.getValue("title"), p.getValue("message"))
        else -> null
    }
}.getOrNull()

private fun mapConfiguredActionToRuleAction(action: ConfiguredAction): RuleAction {
    // Mapping logic from ConfiguredAction (Sealed Class) to RuleAction (Data Class)
    return when (action) {
        is ConfiguredAction.Dnd -> RuleAction("enable_dnd", mapOf("enabled" to action.enabled.toString()))
        is ConfiguredAction.Audio -> {
             RuleAction("set_volume", mapOf(
                 "ring_volume" to action.ringVolume.toString(),
                 "media_volume" to action.mediaVolume.toString(),
                 "alarm_volume" to action.alarmVolume.toString(),
                 "ringer_mode" to action.ringerMode.name
             ))
        }
        is ConfiguredAction.Brightness -> RuleAction("set_brightness", mapOf("level" to action.level.toString()))
        is ConfiguredAction.SendSms -> RuleAction("send_sms", mapOf(
            "message" to action.message,
            "contacts_csv" to requireNotNull(SmsRecipients.encode(action.contactsCsv))
        ))
        is ConfiguredAction.AppAction -> RuleAction("launch_app", mapOf(
            "package_name" to action.packageName,
            "action_type" to action.actionType.name
        ))
        is ConfiguredAction.AutoRotate -> RuleAction("set_auto_rotate", mapOf("enabled" to action.enabled.toString()))
        is ConfiguredAction.ScreenTimeout -> RuleAction("set_screen_timeout", mapOf("duration_ms" to action.durationMs.toString()))
        is ConfiguredAction.BatterySaver -> RuleAction("set_battery_saver", mapOf("enabled" to action.enabled.toString()))
        // Fallback for types not strictly in Executor yet, though covered above
        is ConfiguredAction.NotificationAction -> RuleAction("send_notification", mapOf(
            "title" to action.title,
            "message" to action.text
        ))
        is ConfiguredAction.KeepScreenAwake -> RuleAction("set_screen_timeout", mapOf("duration_ms" to (if (action.enabled) Int.MAX_VALUE else 30000).toString()))
    }
}
