package cl.duoc.deepsource.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.room.Room
import org.robolectric.Shadows.shadowOf
import cl.duoc.deepsource.R
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.repository.DeepSourceRepository
import cl.duoc.deepsource.data.repository.testRepository
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.UserRole
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class WidgetFlowsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val account = User("user-1", "Cuenta de prueba", "test@example.com")

    @Test
    fun listFiltersCatalogAndHidesItWhenSessionChanges() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(app, DeepSourceDatabase::class.java).build()
        val repo = testRepository(database)
        repo.seedIfNeeded()
        database.dao().archiveProject("project-2")
        repo.finishProject("user-admin", "project-3")
        repo.addTimeEntry("project-4", account.id, 2000, "2026-11-26", "Sobretiempo")
        var signedIn: User? = account
        val factory = ProjectListFactory(app, account.id, { signedIn }) { repo.getProjects() }
        factory.onCreate()
        factory.onDataSetChanged()
        assertEquals(2, factory.count)
        val atlas = factory.getViewAt(0)!!.apply(app, FrameLayout(app))
        assertEquals("Proyecto Atlas", atlas.findViewById<TextView>(R.id.widget_project_name).text.toString())
        assertEquals("25%", atlas.findViewById<TextView>(R.id.widget_project_percent).text.toString())
        val overtime = factory.getViewAt(1)!!.apply(app, FrameLayout(app))
        assertTrue(overtime.findViewById<TextView>(R.id.widget_project_percent).text.toString().removeSuffix("%").toInt() > 100)
        assertEquals("project-1".hashCode().toLong(), factory.getItemId(0))
        assertTrue(factory.hasStableIds())
        assertNull(factory.getViewAt(9))
        signedIn = account.copy(id = "another-account")
        assertEquals(0, factory.count)
        assertNull(factory.getViewAt(0))
        signedIn = null
        factory.onDataSetChanged()
        assertEquals(0, factory.count)
        factory.onDestroy()
        database.close()
    }

    @Test
    fun timerSelectionsAndElapsedTimeAreIsolatedByAccount() {
        val owner = WidgetTimer(account.id)
        val other = WidgetTimer("another-account")
        owner.select(app, 17, "project-1", "Atlas", 0)
        owner.setTask(app, 17, "task-1", "Tarea")
        owner.start(app, 17)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        owner.pause(app, 17)
        assertEquals("paused", owner.status(app, 17))
        assertTrue(owner.elapsed(app, 17) >= 61_000)
        assertNull(other.project(app, 17))
        assertNull(other.taskId(app, 17))
        assertEquals(0L, other.elapsed(app, 17))
        owner.finish(app, 17)
        owner.restore(app, 17)
        assertEquals("paused", owner.status(app, 17))
        owner.clear(app, 17)
        assertNull(owner.project(app, 17))
    }

    @Test
    fun timerRestoresSpaciousDetailsAndReturnsToCompactOnResize() {
        val manager = AppWidgetManager.getInstance(app)
        val host = shadowOf(manager)
        val widget = host.createWidget(DeepSourceWidgetProvider::class.java, R.layout.widget_deepsource)
        val provider = DeepSourceWidgetProvider({ account })
        val timer = WidgetTimer(account.id)
        timer.select(app, widget, "project-1", "Proyecto con nombre largo para dos líneas", 0)
        timer.showDetail(app, widget)

        fun resize(width: Int, height: Int) {
            val options = Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, height)
            }
            manager.updateAppWidgetOptions(widget, options)
            provider.onAppWidgetOptionsChanged(app, manager, widget, options)
        }
        fun view(id: Int): View = host.getViewFor(widget).findViewById(id)

        resize(360, 240)
        assertEquals(View.VISIBLE, view(R.id.widget_selected_icon_spacious).visibility)
        assertEquals(2, (view(R.id.widget_selected_name_spacious) as TextView).maxLines)
        assertEquals(View.VISIBLE, view(R.id.widget_timer_status).visibility)

        resize(210, 130)
        assertEquals(View.GONE, view(R.id.widget_selected_icon_spacious).visibility)
        assertEquals(View.VISIBLE, view(R.id.widget_selected_icon).visibility)
        assertEquals(View.VISIBLE, view(R.id.widget_selected_name).visibility)
        assertEquals(1, (view(R.id.widget_selected_name) as TextView).maxLines)
        assertEquals(View.VISIBLE, view(R.id.widget_timer_status).visibility)
        assertEquals((2 * app.resources.displayMetrics.density).toInt(), view(R.id.widget_clock_panel).paddingTop)
        timer.clear(app, widget)
    }

    @Test
    fun authorizedWidgetOpensRegistrationAndSavesTheSelectedTask() {
        val manager = AppWidgetManager.getInstance(app)
        val host = shadowOf(manager)
        val widget = host.createWidget(DeepSourceWidgetProvider::class.java, R.layout.widget_deepsource)
        val database = Room.inMemoryDatabaseBuilder(app, DeepSourceDatabase::class.java).build()
        val fixture = testRepository(database)
        val project = "project-1"
        val tasks = runBlocking { fixture.getTasks(project) }
        var signedIn: User? = account
        val clock = java.time.Clock.fixed(java.time.Instant.parse("2026-12-11T15:00:00Z"), java.time.ZoneId.of("America/Santiago"))
        val provider = DeepSourceWidgetProvider({ signedIn }, clock) { _, owner ->
            DeepSourceRepository(database, owner, clock)
        }
        val timer = WidgetTimer(account.id)
        val prefix = "cl.duoc.deepsource.widget."
        val actions = listOf("SELECT", "BACK", "NEXT_TASK", "START", "PAUSE", "FINISH", "AURORA_FRAME")
        val filter = IntentFilter().apply { actions.forEach { addAction(prefix + it) } }
        app.registerReceiver(provider, filter)

        fun action(suffix: String) = Intent(prefix + suffix)
            .putExtra("widget_account", account.id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget)
        fun send(intent: Intent) {
            app.sendBroadcast(intent)
            shadowOf(Looper.getMainLooper()).idle()
        }
        fun await(condition: () -> Boolean) {
            val end = System.nanoTime() + 5_000_000_000
            while (!condition() && System.nanoTime() < end) Thread.sleep(20)
            assertTrue(condition())
        }
        val select = action("SELECT").putExtra("widget_project_id", project)
        try {
            send(Intent(select).putExtra("widget_open_register", true))
            val navigation = shadowOf(app).nextStartedActivity
            assertEquals(project, navigation?.getStringExtra(cl.duoc.deepsource.MainActivity.EXTRA_PROJECT_ID))
            send(select)
            await { timer.project(app, widget) == project }
            send(action("NEXT_TASK"))
            await { timer.taskId(app, widget) == tasks[0].id }
            send(action("NEXT_TASK"))
            await { timer.taskId(app, widget) == tasks[1].id }
            send(action("START"))
            await { timer.status(app, widget) == "running" }
            send(action("AURORA_FRAME"))
            ShadowSystemClock.advanceBy(Duration.ofSeconds(64))
            send(action("PAUSE"))
            assertEquals("paused", timer.status(app, widget))
            send(action("PAUSE"))
            assertEquals("running", timer.status(app, widget))
            send(action("BACK"))
            assertFalse(timer.isDetail(app, widget))
            timer.showDetail(app, widget)
            provider.onUpdate(app, manager, intArrayOf(widget))
            provider.onAppWidgetOptionsChanged(app, manager, widget, Bundle())
            send(action("FINISH"))
            await { timer.project(app, widget) == null }
            assertEquals(2, runBlocking { database.dao().getTaskMinutes(tasks[1].id) })

            timer.select(app, widget, "missing", "No disponible", 0)
            timer.setTask(app, widget, "missing", "No disponible")
            send(action("START"))
            ShadowSystemClock.advanceBy(Duration.ofSeconds(20))
            send(action("FINISH"))
            await { timer.status(app, widget) == "paused" }
            assertTrue(timer.saveFailed(app, widget))
            signedIn = null
            provider.onAppWidgetOptionsChanged(app, manager, widget, Bundle())
            assertEquals("paused", timer.status(app, widget))
            signedIn = account
            provider.onDeleted(app, intArrayOf(widget))
            assertNull(timer.project(app, widget))
        } finally {
            app.unregisterReceiver(provider)
            database.close()
        }
    }

    @Test
    fun refreshingTheCatalogClearsOnlyInaccessibleWidgetDrafts() = runBlocking {
        val manager = AppWidgetManager.getInstance(app)
        val widget = shadowOf(manager).createWidget(DeepSourceWidgetProvider::class.java, R.layout.widget_deepsource)
        val timer = WidgetTimer(account.id)
        val database = Room.inMemoryDatabaseBuilder(app, DeepSourceDatabase::class.java).build()
        val repo = testRepository(database)
        try {
            val task = repo.getTasks("project-1").first()
            timer.select(app, widget, "former", "Anterior", 1)
            timer.setTask(app, widget, "former-task", "Anterior")
            timer.start(app, widget)
            ShadowSystemClock.advanceBy(Duration.ofSeconds(60))
            timer.pause(app, widget)
            timer.selectOrRestore(app, widget, "project-1", "Atlas", 0)
            timer.setTask(app, widget, task.id, task.name)
            var renderCount = 0
            DeepSourceWidgetProvider.reconcileCatalog(app, account, repo, { account.copy(id = "other") }) { renderCount++ }
            assertEquals(0, renderCount)
            DeepSourceWidgetProvider.reconcileCatalog(app, account, repo, { account }) { renderCount++ }
            assertEquals("project-1", timer.project(app, widget))
            assertEquals(task.id, timer.taskId(app, widget))
            assertEquals(1, renderCount)
            timer.selectOrRestore(app, widget, "former", "Anterior", 1)
            assertEquals(0L, timer.elapsed(app, widget))
            assertNull(timer.taskId(app, widget))
            DeepSourceWidgetProvider.reconcileCatalog(app, account, repo, { account }) { renderCount++ }
            assertNull(timer.project(app, widget))
            assertEquals(2, renderCount)
        } finally {
            database.close()
        }
    }

    @Test
    fun timerActionsHonorEveryRoleAndARevokedRoleImmediately() {
        val manager = AppWidgetManager.getInstance(app)
        val widget = shadowOf(manager).createWidget(DeepSourceWidgetProvider::class.java, R.layout.widget_deepsource)
        var signedIn = account
        val provider = DeepSourceWidgetProvider(accountFor = { signedIn })
        val timer = WidgetTimer(account.id)
        fun tap(action: String) = provider.onReceive(app, Intent("cl.duoc.deepsource.widget.$action")
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget)
            .putExtra("widget_account", account.id))
        for (role in UserRole.entries) {
            signedIn = account.copy(role = role)
            timer.select(app, widget, "project-1", "Atlas", 0)
            timer.setTask(app, widget, "task-1", "Tarea")
            tap("START")
            assertEquals(if (role == UserRole.SUPERVISOR) "ready" else "running", timer.status(app, widget))
            if (role != UserRole.SUPERVISOR) {
                tap("PAUSE")
                assertEquals("paused", timer.status(app, widget))
                signedIn = account.copy(role = UserRole.SUPERVISOR)
                tap("PAUSE")
                tap("FINISH")
                assertEquals("paused", timer.status(app, widget))
            } else {
                tap("FINISH")
                assertEquals("ready", timer.status(app, widget))
            }
            timer.clear(app, widget)
        }
    }

    @Test
    fun widgetTapsFromSignedOutOrDifferentAccountsNeverStartTimer() {
        val widget = shadowOf(AppWidgetManager.getInstance(app))
            .createWidget(DeepSourceWidgetProvider::class.java, R.layout.widget_deepsource)
        val timer = WidgetTimer(account.id)
        timer.select(app, widget, "project-1", "Atlas", 0)
        timer.setTask(app, widget, "task-1", "Tarea")
        var signedIn: User? = null
        val provider = DeepSourceWidgetProvider(accountFor = { signedIn })
        fun start(uid: String) = Intent("cl.duoc.deepsource.widget.START")
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget)
            .putExtra("widget_account", uid)
        provider.onReceive(app, start(account.id))
        assertEquals("ready", timer.status(app, widget))
        signedIn = account
        provider.onReceive(app, start("another-account"))
        assertEquals("ready", timer.status(app, widget))
        provider.onReceive(app, start(account.id))
        assertEquals("running", timer.status(app, widget))
    }
}
