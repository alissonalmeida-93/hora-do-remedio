package com.horadoremedio.app.alarm

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlarmSchedulerTest {

    @Test
    fun scheduleNextAlarm_setsSingleAlarmClockAndCancelsOnPause() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadow = Shadows.shadowOf(alarmManager)

        val scheduler = AlarmScheduler(context)
        val triggerMs = System.currentTimeMillis() + 60_000L
        scheduler.scheduleNextAlarm(triggerMs, isPaused = false)

        val scheduled = shadow.peekNextScheduledAlarm()
        assertNotNull(scheduled)
        assertEquals(triggerMs, scheduled?.triggerAtMs)

        scheduler.cancelAllAlarms()
        assertNull(shadow.peekNextScheduledAlarm())
    }

    @Test
    fun scheduleNextAlarm_whenPaused_cancelsExistingAlarmAndSchedulesNothing() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadow = Shadows.shadowOf(alarmManager)
        val scheduler = AlarmScheduler(context)

        scheduler.scheduleNextAlarm(System.currentTimeMillis() + 60_000L, isPaused = false)
        assertNotNull(shadow.peekNextScheduledAlarm())

        scheduler.scheduleNextAlarm(System.currentTimeMillis() + 120_000L, isPaused = true)
        assertNull(shadow.peekNextScheduledAlarm())
    }

    @Test
    fun scheduleReRing_respects12CycleCeiling() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadow = Shadows.shadowOf(alarmManager)
        val scheduler = AlarmScheduler(context)

        val allowed = scheduler.scheduleReRing(cycleNumber = 2, nowEpochMs = 100_000L)
        assertTrue(allowed)
        val reRing = shadow.peekNextScheduledAlarm()
        assertNotNull(reRing)
        assertEquals(100_000L + AlarmConstants.PAUSE_BETWEEN_RINGS_MS, reRing?.triggerAtMs)

        scheduler.cancelAllAlarms()
        val blocked = scheduler.scheduleReRing(cycleNumber = AlarmConstants.MAX_RERING_CYCLES, nowEpochMs = 200_000L)
        assertEquals(false, blocked)
        assertNull(shadow.peekNextScheduledAlarm())
    }

    @Test
    fun scheduleTestAlarmIn5Seconds_schedulesAtPlus5000ms() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadow = Shadows.shadowOf(alarmManager)
        val scheduler = AlarmScheduler(context)

        val now = 500_000L
        scheduler.scheduleTestAlarmIn5Seconds(nowEpochMs = now)
        val scheduled = shadow.peekNextScheduledAlarm()
        assertNotNull(scheduled)
        assertEquals(now + 5_000L, scheduled?.triggerAtMs)
    }
}
