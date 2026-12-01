# Quick Reference: Automation Actions Module

## 📂 File Locations

All paths below are relative to `app/src/main/java/com/autonion/automationcompanion/`.

### Shared Module (Trigger-Agnostic)
```
automation/actions/
├── models/
│   ├── ActionEnums.kt                # RingerMode, AppActionType, NotificationType
│   ├── AutomationAction.kt           # Sealed class (10 executable, serializable actions)
│   └── ConfiguredAction.kt           # Sealed class (UI configuration state)
├── ui/
│   ├── ActionComponents.kt           # Core action UI controls
│   ├── ActionComponentsNew.kt        # App, Notification, Battery Saver & display controls
│   ├── ActionPicker.kt               # @Composable fun ActionPicker(...)
│   ├── AppPickerActivity.kt          # Installed app selector activity
│   └── AutomationActionLabels.kt     # Human-readable action labels
├── builders/
│   └── ActionBuilder.kt              # buildActions(), isValid(), hasAnyValidAction(), toConfiguredActions()
└── receivers/
    └── DelayedNotificationReceiver.kt # Delivers scheduled/delayed NotificationAction reminders
```

### Trigger Consumers (`features/system_context_automation/`)
* **Location**: `location/ui/SlotConfigScreen.kt`, `location/ui/SlotConfigActivity.kt`, `location/helpers/SendHelper.kt`, `location/permissions/PermissionsPreflight.kt`
* **Battery / Time of Day / Wi-Fi / App Specific**: `battery/`, `timeofday/`, `wifi/`, `app_specific/` + shared `shared/executor/SlotExecutor.kt`

## 🔑 Key Classes

### ConfiguredAction (UI State)
```kotlin
sealed class ConfiguredAction {
    data class Audio(
        val ringVolume: Int,
        val mediaVolume: Int,
        val alarmVolume: Int = 8,
        val ringerMode: RingerMode = RingerMode.NORMAL
    )
    data class Brightness(val level: Int)
    data class Dnd(val enabled: Boolean)
    data class SendSms(val message: String, val contactsCsv: String)
    data class AutoRotate(val enabled: Boolean)
    data class ScreenTimeout(val durationMs: Int)
    data class KeepScreenAwake(val enabled: Boolean)
    data class AppAction(val packageName: String, val actionType: AppActionType)
    data class NotificationAction(
        val title: String,
        val text: String,
        val notificationType: NotificationType = NotificationType.NORMAL,
        val delayMinutes: Int = 0
    )
    data class BatterySaver(val enabled: Boolean)
}
```

### AutomationAction (Executable, Serializable)
```kotlin
@Serializable
sealed class AutomationAction {
    @SerialName("send_sms")
    data class SendSms(val message: String, val contactsCsv: String)

    @SerialName("set_volume")
    data class SetVolume(val ring: Int, val media: Int, val alarm: Int, val ringerMode: RingerMode)

    @SerialName("set_brightness")
    data class SetBrightness(val level: Int)

    @SerialName("set_dnd")
    data class SetDnd(val enabled: Boolean)

    @SerialName("set_auto_rotate")
    data class SetAutoRotate(val enabled: Boolean)

    @SerialName("set_screen_timeout")
    data class SetScreenTimeout(val durationMs: Int)

    @SerialName("set_keep_screen_awake")
    data class SetKeepScreenAwake(val enabled: Boolean)

    @SerialName("app_action")
    data class AppAction(val packageName: String, val actionType: AppActionType)

    @SerialName("notification")
    data class NotificationAction(
        val title: String,
        val text: String,
        val notificationType: NotificationType,
        val delayMinutes: Int
    )

    @SerialName("set_battery_saver")
    data class SetBatterySaver(val enabled: Boolean)
}
```

### ActionBuilder
```kotlin
object ActionBuilder {
    fun buildActions(configuredActions: List<ConfiguredAction>): List<AutomationAction>
    fun isValid(config: ConfiguredAction): Boolean
    fun hasAnyValidAction(configuredActions: List<ConfiguredAction>): Boolean
    fun toConfiguredActions(context: Context, actions: List<AutomationAction>): List<ConfiguredAction>
}
```

### ActionPicker (Main UI Component)
```kotlin
@Composable
fun ActionPicker(
    configuredActions: List<ConfiguredAction>,
    onActionsChanged: (List<ConfiguredAction>) -> Unit,
    onPickContactClicked: (actionIndex: Int) -> Unit,
    onPickAppClicked: (actionIndex: Int) -> Unit,
    dndDisabledReason: String? = null,
    context: Context
)
```

## 🔄 Data Flow

### Saving
```
User configures actions in ActionPicker
    ↓
onActionsChanged() updates List<ConfiguredAction>
    ↓
ActionBuilder.buildActions(configuredActions) → List<AutomationAction>
    ↓
Save to Room Slot and execute via SlotExecutor / SendHelper
```

### Loading
```
Load Slot from database (has List<AutomationAction>)
    ↓
ActionBuilder.toConfiguredActions(context, slot.actions)
    ↓
ActionPicker displays loaded actions
```

## ✅ Implementation Checklist for New Triggers

- [ ] Create `<Trigger>ConfigScreen.kt` in `features/system_context_automation/<trigger>/ui/`
- [ ] Include the shared `ActionPicker` component
- [ ] Manage trigger-specific state (threshold, SSID, schedule, etc.)
- [ ] Convert with `ActionBuilder.buildActions(configuredActions)` when saving

## 🚨 Common Mistakes to Avoid

- ❌ Don't put action models/UI inside a trigger package → ✅ Use `automation/actions/`
- ❌ Don't validate actions in triggers → ✅ Use `ActionBuilder` (`isValid`, `hasAnyValidAction`, `buildActions`)
- ❌ Don't store `ConfiguredAction` in the database → ✅ Convert to `AutomationAction` first

## 📚 Related Documentation

- **ARCHITECTURE_REFACTORING.md** — Original refactoring rationale and architecture design
- **docs/features.md** — User-facing overview of System Context triggers and actions
- **docs/PROJECT_OVERVIEW.md** — Current codebase map and execution flow
