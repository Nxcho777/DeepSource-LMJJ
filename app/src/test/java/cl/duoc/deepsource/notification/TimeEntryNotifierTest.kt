package cl.duoc.deepsource.notification

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import cl.duoc.deepsource.domain.model.TimeEntry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TimeEntryNotifierTest {
    @Test
    fun notificationsAndVisibleContentAreScopedToTheActiveAccount() {
        val context: Context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(NotificationManager::class.java)
        val alice = AndroidTimeEntryNotifier(context, "alice") { true }
        val bob = AndroidTimeEntryNotifier(context, "bob") { true }
        val entry = TimeEntry("same-id", "project", "alice", 15, "2026-12-10", "")
        NotificationPermissionStore(context, "alice").setNotificationsEnabled(true)
        assertFalse(NotificationPermissionStore(context, "bob").notificationsEnabled())
        assertFalse(bob.notifySaved(entry.copy(userId = "bob"), "Bob"))
        NotificationPermissionStore(context, "bob").setNotificationsEnabled(true)
        assertFalse(bob.notifySaved(entry, "Alice"))
        assertTrue(alice.notifySaved(entry, "Alice"))
        assertTrue(bob.notifySaved(entry.copy(userId = "bob"), "Bob"))
        assertEquals(2, manager.activeNotifications.size)
        AndroidTimeEntryNotifier.clearForOtherAccounts(context, "bob")
        val active = manager.activeNotifications.single()
        assertTrue(active.notification.extras.getString(Notification.EXTRA_TEXT)!!.endsWith("Bob"))
        AndroidTimeEntryNotifier.clearForOtherAccounts(context, null)
        assertTrue(manager.activeNotifications.isEmpty())
        assertTrue(NotificationPermissionStore(context, "alice").notificationsEnabled())
    }

    @Test
    fun respectsOptInAndPostsOneNotificationPerSavedEntry() {
        val context: Context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(NotificationManager::class.java)
        val store = NotificationPermissionStore(context)
        val entry = TimeEntry("entry-ev4", "atlas", "u", 75, "2026-11-26", "Registro")
        val notifier = AndroidTimeEntryNotifier(context) { true }
        assertFalse(notifier.notifySaved(entry, "Atlas"))
        assertTrue(manager.activeNotifications.isEmpty())
        store.setNotificationsEnabled(true)
        assertFalse(AndroidTimeEntryNotifier(context) { false }.notifySaved(entry, "Atlas"))
        assertTrue(manager.activeNotifications.isEmpty())
        assertTrue(notifier.notifySaved(entry, "Atlas"))
        assertTrue(notifier.notifySaved(entry, "Atlas"))
        val active = manager.activeNotifications.single()
        assertTrue(active.tag.endsWith("/entry-ev4"))
        assertEquals("Horas registradas correctamente", active.notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Se registraron 1 h 15 min en Atlas", active.notification.extras.getString(Notification.EXTRA_TEXT))
        assertNotNull(active.notification.contentIntent)
        assertEquals(AndroidTimeEntryNotifier.CHANNEL_ID, active.notification.channelId)
        assertTrue(AndroidTimeEntryNotifier.canPostNotifications(context))
        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse(AndroidTimeEntryNotifier.canPostNotifications(context))
    }
}
