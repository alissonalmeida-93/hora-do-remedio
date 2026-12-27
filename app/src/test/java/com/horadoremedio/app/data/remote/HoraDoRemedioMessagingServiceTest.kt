package com.horadoremedio.app.data.remote

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.horadoremedio.app.data.local.SettingsStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class HoraDoRemedioMessagingServiceTest {

    private lateinit var context: Context
    private lateinit var settings: SettingsStore
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        settings = SettingsStore(context)
        notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.cancelAll()
    }

    @Test
    fun caregiverAlertsMuted_suppressesDelayedSkippedAndPrnNotifications_whileUnmutedPostsThem() = runTest {
        val service = Robolectric.buildService(HoraDoRemedioMessagingService::class.java).create().get()
        val shadowNm = shadowOf(notificationManager)

        // Muted -> no notifications shown for DELAYED_DOSE, SKIPPED_DOSE, PRN_LOGGED
        settings.update { it.copy(caregiverAlertsMuted = true) }
        service.processIncomingMessage(mapOf("type" to "DELAYED_DOSE", "title" to "Atraso", "body" to "Dipirona"), null, null)
        service.processIncomingMessage(mapOf("type" to "SKIPPED_DOSE", "title" to "Pulado", "body" to "Losartana"), null, null)
        service.processIncomingMessage(mapOf("type" to "PRN_LOGGED", "title" to "PRN", "body" to "Dipirona"), null, null)
        assertEquals("Muted caregiver must see 0 push notifications", 0, shadowNm.allNotifications.size)

        // Unmuted -> notification is posted
        settings.update { it.copy(caregiverAlertsMuted = false) }
        service.processIncomingMessage(mapOf("type" to "DELAYED_DOSE", "title" to "Atraso", "body" to "Dipirona"), null, null)
        assertEquals("Unmuted caregiver must receive push notification", 1, shadowNm.allNotifications.size)
    }
}
