package com.autonion.automationcompanion.automation.actions.builders

import android.content.Context
import com.autonion.automationcompanion.automation.actions.models.AutomationAction
import com.autonion.automationcompanion.automation.actions.models.ConfiguredAction
import com.autonion.automationcompanion.automation.actions.models.SmsRecipients

/**
 * ActionBuilder converts user-configured actions (ConfiguredAction) into executable actions (AutomationAction).
 * This is the single place where validation and conversion logic lives.
 *
 * Design principles:
 * - Trigger-agnostic: no knowledge of location, battery, time, or any other trigger context
 * - Validation-focused: ensures only valid actions are built
 * - Reusable: any trigger type can use this builder
 */
object ActionBuilder {

    /**
     * Converts a list of ConfiguredActions to executable AutomationActions.
     * Invalid actions are filtered out (e.g., SMS with no contacts).
     *
     * @param configuredActions List of configuration states from the user
     * @return List of valid, executable AutomationActions
     */
    fun buildActions(configuredActions: List<ConfiguredAction>): List<AutomationAction> {
        return configuredActions.mapNotNull { config ->
            when (config) {
                is ConfiguredAction.Audio -> {
                    AutomationAction.SetVolume(
                        config.ringVolume,
                        config.mediaVolume,
                        config.alarmVolume,
                        config.ringerMode
                    )
                }

                is ConfiguredAction.Brightness -> {
                    AutomationAction.SetBrightness(config.level)
                }

                is ConfiguredAction.Dnd -> {
                    AutomationAction.SetDnd(config.enabled)
                }

                is ConfiguredAction.SendSms -> {
                    SmsRecipients.encode(config.contactsCsv)?.takeIf { config.message.isNotBlank() }
                        ?.let { AutomationAction.SendSms(config.message, it) }
                }

                // ───────────── Display Actions ─────────────

                is ConfiguredAction.AutoRotate -> {
                    AutomationAction.SetAutoRotate(config.enabled)
                }

                is ConfiguredAction.ScreenTimeout -> {
                    AutomationAction.SetScreenTimeout(config.durationMs)
                }

                is ConfiguredAction.KeepScreenAwake -> {
                    AutomationAction.SetKeepScreenAwake(config.enabled)
                }

                // ============ NEW ACTIONS ============

                is ConfiguredAction.AppAction -> {
                    // Validation: App action requires non-empty package name
                    if (config.packageName.isNotBlank()) {
                        AutomationAction.AppAction(config.packageName, config.actionType)
                    } else {
                        null
                    }
                }

                is ConfiguredAction.NotificationAction -> {
                    // Validation: Notification requires non-empty title and text
                    if (config.title.isNotBlank() && config.text.isNotBlank()) {
                        AutomationAction.NotificationAction(
                            config.title,
                            config.text,
                            config.notificationType,
                            config.delayMinutes
                        )
                    } else {
                        null
                    }
                }

                is ConfiguredAction.BatterySaver -> {
                    AutomationAction.SetBatterySaver(config.enabled)
                }
            }
        }
    }

    /**
     * Validates whether a single ConfiguredAction is valid and can be converted to AutomationAction.
     * Useful for pre-save validation in UI.
     *
     * @param config The configuration to validate
     * @return true if the action is valid, false otherwise
     */
    fun isValid(config: ConfiguredAction): Boolean {
        return when (config) {
            is ConfiguredAction.Audio -> true
            is ConfiguredAction.Brightness -> true
            is ConfiguredAction.Dnd -> true
            is ConfiguredAction.SendSms -> {
                config.message.isNotBlank() && SmsRecipients.encode(config.contactsCsv) != null
            }
            // Display actions: all have safe defaults
            is ConfiguredAction.AutoRotate -> true
            is ConfiguredAction.ScreenTimeout -> true
            is ConfiguredAction.KeepScreenAwake -> true
            // New actions
            is ConfiguredAction.AppAction -> config.packageName.isNotBlank()
            is ConfiguredAction.NotificationAction ->
                config.title.isNotBlank() && config.text.isNotBlank()
            is ConfiguredAction.BatterySaver -> true
        }
    }

    /**
     * Checks if at least one valid action exists in the list.
     * Useful for disabling the save button when no actions are configured.
     */
    fun hasAnyValidAction(configuredActions: List<ConfiguredAction>): Boolean {
        // Never silently discard an incomplete SMS when another action is valid.
        return configuredActions.any(::isValid) &&
            configuredActions.none { it is ConfiguredAction.SendSms && !isValid(it) }
    }

    /**
     * Converts executable AutomationActions back to ConfiguredActions for editing.
     *
     * @param context Context needed for resolving resources/contracts if necessary
     * @param actions List of executable actions
     * @return List of UI configuration models
     */
    fun toConfiguredActions(context: Context, actions: List<AutomationAction>): List<ConfiguredAction> {
        return actions.map { action ->
            when (action) {
                is AutomationAction.SetVolume -> ConfiguredAction.Audio(
                    ringVolume = action.ring,
                    mediaVolume = action.media,
                    alarmVolume = action.alarm,
                    ringerMode = action.ringerMode
                )
                is AutomationAction.SetBrightness -> ConfiguredAction.Brightness(
                    level = action.level
                )
                is AutomationAction.SetDnd -> ConfiguredAction.Dnd(
                    enabled = action.enabled
                )
                is AutomationAction.SendSms -> ConfiguredAction.SendSms(
                    message = action.message,
                    contactsCsv = action.contactsCsv
                )
                is AutomationAction.SetAutoRotate -> ConfiguredAction.AutoRotate(
                    enabled = action.enabled
                )
                is AutomationAction.SetScreenTimeout -> ConfiguredAction.ScreenTimeout(
                    durationMs = action.durationMs
                )
                is AutomationAction.SetKeepScreenAwake -> ConfiguredAction.KeepScreenAwake(
                    enabled = action.enabled
                )
                is AutomationAction.AppAction -> ConfiguredAction.AppAction(
                    packageName = action.packageName,
                    actionType = action.actionType
                )
                is AutomationAction.NotificationAction -> ConfiguredAction.NotificationAction(
                    title = action.title,
                    text = action.text,
                    notificationType = action.notificationType,
                    delayMinutes = action.delayMinutes
                )
                is AutomationAction.SetBatterySaver -> ConfiguredAction.BatterySaver(
                    enabled = action.enabled
                )
            }
        }
    }
}
