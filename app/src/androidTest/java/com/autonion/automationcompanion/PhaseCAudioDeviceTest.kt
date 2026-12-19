package com.autonion.automationcompanion

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.UiAutomation
import android.app.PendingIntent
import android.content.Intent
import com.autonion.automationcompanion.features.system_context_automation.timeofday.engine.TimeOfDayReceiver
import com.autonion.automationcompanion.features.system_context_automation.location.data.db.AppDatabase
import com.autonion.automationcompanion.features.system_context_automation.shared.models.TriggerConfig
import kotlinx.serialization.json.Json
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.autonion.automationcompanion.automation.actions.models.AutomationAction
import com.autonion.automationcompanion.automation.actions.models.RingerMode
import com.autonion.automationcompanion.features.cross_device_automation.CrossDeviceAutomationManager
import com.autonion.automationcompanion.features.cross_device_automation.actions.ActionExecutor
import com.autonion.automationcompanion.features.cross_device_automation.domain.RuleAction
import com.autonion.automationcompanion.features.cross_device_automation.engine.HardwareButtonMapper
import com.autonion.automationcompanion.features.system_context_automation.location.data.models.Slot
import com.autonion.automationcompanion.features.system_context_automation.location.helpers.SendHelper
import com.autonion.automationcompanion.features.system_context_automation.wifi.ui.WiFiConfigActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in readback check. Never start a real geofence, run a saved rule or send a PC command. */
@RunWith(AndroidJUnit4::class)
class PhaseCAudioDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)
    private val streams = listOf(AudioManager.STREAM_RING, AudioManager.STREAM_MUSIC, AudioManager.STREAM_ALARM)
    private fun values() = streams.map { audio.getStreamVolume(it) }
    private fun note(text: String) = inst.sendStatus(0, Bundle().apply { putString("stream", "\nPHASEC $text\n") })
    private fun display(on: Boolean) {
        val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val key = if (on) "KEYCODE_WAKEUP" else "KEYCODE_SLEEP"
        ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand("input keyevent $key")).use { it.readBytes() }
        repeat(40) {
            if (power.isInteractive == on) return
            SystemClock.sleep(100)
        }
        error("Display did not change")
    }

    private fun quiet() {
        check(!HardwareButtonMapper.isActive.value && !audio.isMusicActive && !audio.isVolumeFixed)
        check(audio.mode == AudioManager.MODE_NORMAL && audio.ringerMode == AudioManager.RINGER_MODE_NORMAL)
        check(app.getSystemService(NotificationManager::class.java).currentInterruptionFilter ==
            NotificationManager.INTERRUPTION_FILTER_ALL)
        val nextAlarm = app.getSystemService(AlarmManager::class.java).nextAlarmClock
        check(nextAlarm == null || nextAlarm.triggerTime > System.currentTimeMillis() + 120_000)
        if (Build.VERSION.SDK_INT >= 26) {
            // The previous action may have played Android's short confirmation tone.
            val deadline = SystemClock.elapsedRealtime() + 6_000
            while (audio.activePlaybackConfigurations.isNotEmpty() && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(150)
            }
            check(audio.activePlaybackConfigurations.isEmpty() && !audio.isMusicActive)
        }
    }

    /** On an empty disposable emulator, let the real receiver run after instrumentation exits. */
    @Test fun scheduleBackgroundCheck() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("phaseCAlarm") == "disposable")
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") && Build.VERSION.SDK_INT == 37)
        val alarms = app.getSystemService(AlarmManager::class.java)
        check(alarms.canScheduleExactAlarms())
        val target = if (values() == listOf(3, 3, 4)) listOf(5, 5, 6) else listOf(3, 3, 4)
        val id = runBlocking {
            val dao = AppDatabase.get(app).slotDao()
            check(dao.getAllEnabled().isEmpty())
            dao.insert(Slot(
                triggerType = "TIME_OF_DAY",
                triggerConfigJson = Json.encodeToString(TriggerConfig.TimeOfDay.serializer(),
                    TriggerConfig.TimeOfDay(hour = 0, minute = 0, repeatDaily = false)),
                actions = listOf(AutomationAction.SetVolume(target[0], target[1], target[2], RingerMode.NORMAL))
            ))
        }
        val intent = Intent(app, TimeOfDayReceiver::class.java).apply {
            action = TimeOfDayReceiver.ACTION_TIME_ALARM
            putExtra(TimeOfDayReceiver.EXTRA_SLOT_ID, id)
        }
        val alarm = PendingIntent.getBroadcast(app, id.toInt(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 15_000, alarm)
        note("scheduled background slot $id")
    }

    @Test fun screenOffVolumeReadback() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("phaseCAudio") == "yes" && Build.VERSION.SDK_INT >= 28)
        assumeTrue((android.os.Process.myUid() / 100000 == 10 && Build.MODEL == "RMX5061") ||
            Build.HARDWARE in setOf("ranchu", "goldfish"))
        check(power.isInteractive)
        quiet()
        val before = values()
        val lower = streams.mapIndexed { i, stream ->
            check(!audio.isStreamMute(stream))
            check(before[i] > audio.getStreamMinVolume(stream) + 1)
            before[i] - 1
        }
        note("ring/media/alarm before=$before lower=$lower")
        val desktop = ActionExecutor(app, CrossDeviceAutomationManager.getInstance(app).networkingManager)
        try {
            display(false)
            SystemClock.sleep(1800)
            for (type in listOf("TIME_OF_DAY", "LOCATION", "WIFI", "DESKTOP")) {
                quiet()
                check(!power.isInteractive)
                val goal = if (values() == lower) before else lower
                val action = AutomationAction.SetVolume(goal[0], goal[1], goal[2], RingerMode.NORMAL)
                val slot = Slot(id = -1001, triggerType = type, actions = listOf(action))
                val result = runBlocking {
                    when (type) {
                        "LOCATION" -> SendHelper.executeClaimedLocationActions(app, slot).single()
                        "DESKTOP" -> desktop.execute(RuleAction("set_volume", mapOf(
                            "ring_volume" to goal[0].toString(), "media_volume" to goal[1].toString(),
                            "alarm_volume" to goal[2].toString(), "ringer_mode" to "NORMAL")))!!
                        else -> SendHelper.executeClaimedSystemActions(app, slot).single()
                    }
                }
                SystemClock.sleep(1100)
                val actual = values()
                note("$type requested=$goal actual=$actual screenOff=${!power.isInteractive} verified=${result.matches}")
                assertEquals(result.detail, goal == actual, result.matches)
                check(!power.isInteractive)
                check(actual.indices.all { actual[it] in lower[it]..before[it] })
            }
        } finally {
            display(true)
            if (values() != before) {
                ActivityScenario.launch(WiFiConfigActivity::class.java).use { scenario ->
                    scenario.onActivity {
                        streams.forEachIndexed { i, stream ->
                            if (audio.getStreamVolume(stream) == lower[i]) audio.setStreamVolume(stream, before[i], 0)
                        }
                    }
                    SystemClock.sleep(500)
                }
            }
            note("restored=${values()}")
            assertEquals(before, values())
            assertEquals(AudioManager.RINGER_MODE_NORMAL, audio.ringerMode)
        }
    }
}
