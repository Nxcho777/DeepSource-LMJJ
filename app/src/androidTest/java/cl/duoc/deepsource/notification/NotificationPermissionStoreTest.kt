package cl.duoc.deepsource.notification

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.os.SystemClock
import androidx.test.filters.SdkSuppress
import cl.duoc.deepsource.domain.model.TimeEntry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotificationPermissionStoreTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences("notification_permission", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        context.getSharedPreferences("notification_permission", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    @SdkSuppress(minSdkVersion = 33)
    fun actualAndroidPermissionStillRequiresOptInForEachAccount() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(NotificationManager::class.java)
        val first = NotificationPermissionStore(context, "permission-test-first")
        val second = NotificationPermissionStore(context, "permission-test-second")
        val notifier = AndroidTimeEntryNotifier(context, "permission-test-first")
        val entry = TimeEntry("notification-platform-check", "project", "permission-test-first", 15, "2026-12-10", "")
        first.setNotificationsEnabled(false)
        second.setNotificationsEnabled(false)
        fun activeCount() = manager.activeNotifications.count { it.tag?.endsWith(entry.id) == true }
        try {
            assertTrue(AndroidTimeEntryNotifier.canPostNotifications(context))
            assertFalse(notifier.notifySaved(entry, "Proyecto de prueba"))
            first.setNotificationsEnabled(true)
            assertTrue(notifier.notifySaved(entry, "Proyecto de prueba"))
            awaitNotificationCount(1, ::activeCount)
            assertFalse(AndroidTimeEntryNotifier(context, "permission-test-second")
                .notifySaved(entry.copy(userId = "permission-test-second"), "Proyecto de prueba"))
            AndroidTimeEntryNotifier.clearForOtherAccounts(context, "permission-test-second")
            awaitNotificationCount(0, ::activeCount)
        } finally {
            first.setNotificationsEnabled(false)
            second.setNotificationsEnabled(false)
            AndroidTimeEntryNotifier.clearForOtherAccounts(context, null)
        }
    }

    private fun awaitNotificationCount(expected: Int, count: () -> Int) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (count() != expected && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(25)
        }
        assertEquals(expected, count())
    }

    @Test
    fun firstStartDefaultsOffAndPreferenceSurvivesRecreation() {
        val store = NotificationPermissionStore(context)
        assertFalse(store.notificationsEnabled())

        assertTrue(store.setNotificationsEnabled(true))
        assertTrue(NotificationPermissionStore(context).notificationsEnabled())

        assertFalse(store.setNotificationsEnabled(false))
        assertFalse(NotificationPermissionStore(context).notificationsEnabled())
    }
}
