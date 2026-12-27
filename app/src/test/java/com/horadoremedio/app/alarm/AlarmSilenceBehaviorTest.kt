package com.horadoremedio.app.alarm

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AlarmSilenceBehaviorTest {

    private lateinit var context: Context
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancelAll()
        AlarmRuntimeState.setRinging(false)
    }

    @Test
    fun silenceAlarmHelper_clearsRingingAndCancelsOnlyReRing() {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAm = shadowOf(alarmManager)
        val scheduler = AlarmScheduler(context)

        val now = System.currentTimeMillis()
        val nextDose = now + 300_000L
        scheduler.scheduleNextAlarm(nextDose, isPaused = false)
        scheduler.scheduleReRing(cycleNumber = 1, nowEpochMs = now)
        AlarmRuntimeState.setRinging(true)

        AlarmForegroundService.silenceAlarm(context)

        assertFalse(AlarmRuntimeState.isRinging.value)
        val remaining = shadowAm.scheduledAlarms
        assertEquals(1, remaining.size)
        assertEquals(nextDose, remaining.first().triggerAtMs)
    }

    @Test
    fun serviceLifecycle_silenceKeepsOngoingNotification_stopRemovesIt() {
        val shadowNm = shadowOf(notificationManager)
        val controller = Robolectric.buildService(AlarmForegroundService::class.java).create()
        val service = controller.get()

        val startIntent = Intent(context, AlarmForegroundService::class.java).apply {
            action = AlarmConstants.ACTION_TEST_ALARM
            putExtra(AlarmConstants.EXTRA_IS_TEST, true)
        }
        service.onStartCommand(startIntent, 0, 1)

        assertTrue(AlarmRuntimeState.isRinging.value)
        val ringingNotif = shadowNm.getNotification(AlarmConstants.NOTIFICATION_ID_ALARM)
        assertNotNull(ringingNotif)
        assertTrue((ringingNotif.flags and Notification.FLAG_ONGOING_EVENT) != 0)

        val silenceIntent = Intent(context, AlarmForegroundService::class.java).apply {
            action = AlarmConstants.ACTION_SILENCE_ALARM
        }
        service.onStartCommand(silenceIntent, 0, 2)

        assertFalse(AlarmRuntimeState.isRinging.value)
        val silencedNotif = shadowNm.getNotification(AlarmConstants.NOTIFICATION_ID_ALARM)
        assertNotNull(silencedNotif)
        assertTrue((silencedNotif.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        assertTrue(
            silencedNotif.extras.getString(Notification.EXTRA_TITLE).orEmpty()
                .contains("Som desligado")
        )

        val stopIntent = Intent(context, AlarmForegroundService::class.java).apply {
            action = AlarmConstants.ACTION_STOP_ALARM
        }
        service.onStartCommand(stopIntent, 0, 3)

        assertFalse(AlarmRuntimeState.isRinging.value)
        assertNull(shadowNm.getNotification(AlarmConstants.NOTIFICATION_ID_ALARM))
        controller.destroy()
    }
}
