package cl.duoc.deepsource.widget

import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.os.Looper
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.room.Room
import org.robolectric.Shadows.shadowOf
import cl.duoc.deepsource.R
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.remote.ProfileDto
import cl.duoc.deepsource.data.remote.ProfileUpdate
import cl.duoc.deepsource.data.remote.ProjectDto
import cl.duoc.deepsource.data.remote.TimeEntryDto
import cl.duoc.deepsource.data.remote.TimeUpload
import cl.duoc.deepsource.data.remote.WorklogDto
import cl.duoc.deepsource.data.remote.WorkspaceApi
import cl.duoc.deepsource.data.repository.DeepSourceRepository
import cl.duoc.deepsource.data.repository.WorklogSync
import cl.duoc.deepsource.data.repository.testRepository
import cl.duoc.deepsource.domain.model.SyncState
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.UserRole
import cl.duoc.deepsource.notification.NotificationPermissionStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Executor
import java.time.Duration
import kotlin.concurrent.thread
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.HttpException
import retrofit2.Response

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
        owner.finish(app, 17, "2026-12-11")
        owner.restore(app, 17)
        assertEquals("paused", owner.status(app, 17))
        owner.clear(app, 17)
        assertNull(owner.project(app, 17))
    }

    @Test
    fun timerUsesPairedLegacyDimensionsForEachOrientation() {
        val sizes = mutableListOf<SizeF>()
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 418)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 520)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 175)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 238)
        }
        sizedWidgetTimerViews(options) { size ->
            sizes.add(size)
            RemoteViews(app.packageName, R.layout.widget_deepsource_timer)
        }
        assertEquals(listOf(SizeF(418f, 238f), SizeF(520f, 175f)), sizes)
        assertTrue(useExpandedWidgetTimer(app, 418, 238))
        assertFalse(useExpandedWidgetTimer(app, 520, 175))
    }

    @Test
    @Config(sdk = [35])
    fun timerUsesExactLauncherSizesAheadOfTheLegacyRange() {
        val exact = arrayListOf(SizeF(428.57144f, 241.14285f), SizeF(520f, 180f))
        val options = Bundle().apply {
            putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, exact)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 140)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 100)
        }
        val sizes = mutableListOf<SizeF>()
        sizedWidgetTimerViews(options) { size ->
            sizes.add(size)
            RemoteViews(app.packageName, R.layout.widget_deepsource_timer)
        }
        assertEquals(exact, sizes)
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

        resize(429, 241)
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
        val scheduled = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val provider = DeepSourceWidgetProvider({ signedIn }, clock,
            enqueueSync = { _, uid -> scheduled.add(uid) }) { _, owner ->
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
            val end = System.nanoTime() + Duration.ofSeconds(15).toNanos()
            while (!condition() && System.nanoTime() < end) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertTrue("Estado: ${timer.status(app, widget)}. " +
                ShadowLog.getLogsForTag("DeepSourceWidget").joinToString { "${it.msg} ${it.throwable}" }, condition())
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
            assertEquals(listOf(account.id), scheduled.toList())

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
    @Suppress("DEPRECATION")
    fun compactClockActionsAndTaskControlFitAtTheMinimumWithLargeFonts() {
        val manager = AppWidgetManager.getInstance(app)
        val host = shadowOf(manager)
        val widget = host.createWidget(DeepSourceWidgetProvider::class.java, R.layout.widget_deepsource)
        val provider = DeepSourceWidgetProvider({ account })
        val timer = WidgetTimer(account.id)
        val resources = app.resources
        val original = Configuration(resources.configuration)
        val density = resources.displayMetrics.density
        fun pixels(dp: Int) = (dp * density + 0.5f).toInt()
        fun checkBounds(root: ViewGroup, id: Int, minHeight: Int = 1): View {
            val view = root.findViewById<View>(id)
            assertEquals(View.VISIBLE, view.visibility)
            val bounds = Rect(0, 0, view.width, view.height)
            root.offsetDescendantRectToMyCoords(view, bounds)
            assertTrue("Vista recortada: $id, $bounds", bounds.left >= 0 && bounds.top >= 0 &&
                bounds.right <= root.width && bounds.bottom <= root.height && bounds.height() >= pixels(minHeight))
            return view
        }
        try {
            timer.select(app, widget, "project-1", "Proyecto con nombre largo", 0)
            timer.setTask(app, widget, "task", "Tarea con nombre suficientemente largo")
            for (scale in listOf(1f, 2f)) {
                resources.updateConfiguration(Configuration(original).apply { fontScale = scale }, resources.displayMetrics)
                val options = Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 140)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 100)
                }
                manager.updateAppWidgetOptions(widget, options)
                fun measure(): ViewGroup {
                    provider.onAppWidgetOptionsChanged(app, manager, widget, options)
                    val root = host.getViewFor(widget) as ViewGroup
                    root.measure(View.MeasureSpec.makeMeasureSpec(pixels(140), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(pixels(100), View.MeasureSpec.EXACTLY))
                    root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                    return root
                }

                timer.select(app, widget, "project-1", "Proyecto con nombre largo", 0)
                timer.setTask(app, widget, "task", "Tarea con nombre suficientemente largo")
                val ready = measure()
                checkBounds(ready, R.id.widget_task_select, 48)
                checkBounds(ready, R.id.widget_start, 48)
                timer.start(app, widget)
                ShadowSystemClock.advanceBy(Duration.ofHours(4))
                timer.pause(app, widget)
                val paused = measure()
                val clock = checkBounds(paused, R.id.widget_timer) as TextView
                assertEquals("4:00:00", clock.text.toString())
                for (control in listOf(clock, checkBounds(paused, R.id.widget_pause, 48), checkBounds(paused, R.id.widget_finish, 48))) {
                    val text = control as TextView
                    assertTrue(text.paint.measureText(text.text.toString()) <= text.width)
                }
            }
        } finally {
            resources.updateConfiguration(original, resources.displayMetrics)
            timer.clear(app, widget)
        }
    }

    @Test
    fun taskPickerUsesCollectionRowAndRejectsObsoleteLoadsAndOtherAccounts() {
        val manager = AppWidgetManager.getInstance(app)
        val host = shadowOf(manager)
        val widget = host.createWidget(DeepSourceWidgetProvider::class.java, R.layout.widget_deepsource)
        val timer = WidgetTimer(account.id)
        val database = Room.inMemoryDatabaseBuilder(app, DeepSourceDatabase::class.java).build()
        val fixture = testRepository(database)
        val project = "project-1"
        val tasks = runBlocking { fixture.getTasks(project) }
        val queued = ArrayDeque<Runnable>()
        var signedIn: User? = account
        val provider = DeepSourceWidgetProvider({ signedIn }, executor = Executor { queued.addLast(it) }) { _, owner ->
            DeepSourceRepository(database, owner)
        }
        fun action(name: String) = Intent("cl.duoc.deepsource.widget.$name")
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget).putExtra("widget_account", account.id)
        fun tap(name: String) = provider.onReceive(app, action(name))
        fun completeLookup() {
            queued.removeFirst().run()
            shadowOf(Looper.getMainLooper()).idle()
        }
        try {
            timer.select(app, widget, project, "Atlas", 0)
            tap("START")
            tap("OPEN_TASKS")
            completeLookup()
            assertEquals("ready", timer.status(app, widget))
            assertNull(timer.taskId(app, widget))

            fun rowClick(index: Int): Intent {
                val token = requireNotNull(timer.pickerId(app, widget))
                val collection = host.getViewFor(widget).findViewById<View>(R.id.widget_task_list)
                val template = requireNotNull(collection.tag as? PendingIntent)
                val factory = TaskListFactory(app, account.id, project, widget, token, { signedIn }) { _, id ->
                    fixture.getTasks(id)
                }
                factory.onDataSetChanged()
                val remoteRow = requireNotNull(factory.getViewAt(index))
                ReflectionHelpers.callInstanceMethod<Unit>(remoteRow, "setIsWidgetCollectionChild",
                    ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType!!, true))
                val row = remoteRow.apply(app, FrameLayout(app))
                assertEquals(tasks[index].name, row.findViewById<TextView>(R.id.widget_task_row_name).text.toString())
                val fillInTag = app.resources.getIdentifier("fillInIntent", "id", "android")
                val payload = requireNotNull(row.getTag(fillInTag) as? Intent)
                signedIn = account.copy(id = "another-account")
                assertEquals(0, factory.count)
                assertNull(factory.getViewAt(index))
                signedIn = account
                return Intent(shadowOf(template).savedIntent).apply { fillIn(payload, 0) }
            }

            val stale = rowClick(0)
            provider.onReceive(app, stale)
            provider.onReceive(app, action("CLOSE_TASKS").putExtra("widget_picker", timer.pickerId(app, widget)))
            tap("OPEN_TASKS")
            completeLookup()
            assertNull(timer.taskId(app, widget))
            provider.onReceive(app, stale)
            assertTrue(queued.isEmpty())

            val current = rowClick(1)
            provider.onReceive(app, current)
            signedIn = account.copy(id = "another-account")
            completeLookup()
            assertNull(timer.taskId(app, widget))
            assertNull(WidgetTimer(signedIn!!.id).taskId(app, widget))
            signedIn = account
            provider.onReceive(app, current)
            completeLookup()
            assertEquals(tasks[1].id, timer.taskId(app, widget))
            assertFalse(timer.isTaskPicker(app, widget))
            tap("START")
            assertEquals("running", timer.status(app, widget))
            tap("OPEN_TASKS")
            assertFalse(timer.isTaskPicker(app, widget))
        } finally {
            timer.clear(app, widget)
            database.close()
        }
    }

    private enum class SaveStage { BEFORE_ROOM, PENDING, SYNCED, REJECTED, PURGED }

    @Test
    fun coldWidgetUpdateRestartsAnInterruptedSaveAfterAuthLoads() = runBlocking {
        verifySaveRecovery(SaveStage.BEFORE_ROOM)
        verifySaveRecovery(SaveStage.PENDING)
    }

    @Test
    fun recoveryAfterSyncReusesTheConfirmedIdAndPreservesARejectedDraft() = runBlocking {
        verifySaveRecovery(SaveStage.SYNCED)
        verifySaveRecovery(SaveStage.REJECTED)
        verifySaveRecovery(SaveStage.PURGED)
    }

    private suspend fun verifySaveRecovery(stage: SaveStage) {
        val manager = AppWidgetManager.getInstance(app)
        val host = shadowOf(manager)
        val widget = host.createWidget(DeepSourceWidgetProvider::class.java, R.layout.widget_deepsource)
        val databaseName = "widget-recovery-$widget.db"
        fun openDatabase() = Room.databaseBuilder(app, DeepSourceDatabase::class.java, databaseName).build()
        var database = openDatabase()
        val date = "2026-12-11"
        val clock = Clock.fixed(Instant.parse("${date}T15:00:00Z"), ZoneId.of("America/Santiago"))
        val projectId = "project-1"
        val timer = WidgetTimer(account.id)
        val notifications = app.getSystemService(NotificationManager::class.java)
        val permission = NotificationPermissionStore(app, account.id)
        try {
            val fixture = testRepository(database)
            val task = fixture.getTasks(projectId).first()
            val project = fixture.getProjects().first { it.id == projectId }
            val baseline = project.registeredMinutes
            val taskBaseline = database.dao().getTaskMinutes(task.id)
            timer.select(app, widget, project.id, project.name, project.iconIndex)
            timer.setTask(app, widget, task.id, task.name)
            timer.start(app, widget)
            ShadowSystemClock.advanceBy(Duration.ofSeconds(65))
            val save = requireNotNull(timer.finish(app, widget, date))
            val preferenceName = "deepsource_widget_timer_${DeepSourceDatabase.accountDatabaseName(account.id)}"
            val preferenceFile = app.dataDir.resolve("shared_prefs/$preferenceName.xml")
            assertTrue("La operación debe estar escrita en disco", preferenceFile.readText().contains(save.id))
            if (stage != SaveStage.BEFORE_ROOM) {
                DeepSourceRepository(database, account, clock).addTimeEntry(projectId, account.id, 2, date,
                    "Tiempo registrado desde widget", task.id, save.id)
            }
            var uploadCount = 0
            if (stage in setOf(SaveStage.SYNCED, SaveStage.REJECTED, SaveStage.PURGED)) {
                val api = object : WorkspaceApi {
                    var saved: TimeEntryDto? = null
                    override suspend fun profile(): ProfileDto = error("No se consulta el perfil")
                    override suspend fun rename(request: ProfileUpdate): ProfileDto = error("No se modifica el perfil")
                    override suspend fun worklog(projectId: String) = WorklogDto(
                        ProjectDto(projectId, project.name, project.description, project.client, project.totalMinutes,
                            project.iconIndex, false, registeredMinutes = baseline + (saved?.minutes ?: 0)),
                        listOfNotNull(saved)
                    )
                    override suspend fun upload(projectId: String, id: String, entry: TimeUpload): TimeEntryDto {
                        uploadCount++
                        assertEquals(save.id, id)
                        if (stage == SaveStage.REJECTED) {
                            throw HttpException(Response.error<Unit>(409, "Proyecto cerrado".toResponseBody()))
                        }
                        return TimeEntryDto(id, projectId, entry.taskId, account.id, entry.minutes, entry.date, entry.note)
                            .also { saved = it }
                    }
                }
                val sync = WorklogSync(database, api, account.id)
                sync.uploadPending()
                if (stage == SaveStage.SYNCED) sync.reconcile(api.worklog(projectId))
                if (stage == SaveStage.PURGED) sync.prune(emptySet())
                assertEquals(1, uploadCount)
            }
            database.close()
            database = openDatabase()
            notifications.cancelAll()
            assertTrue(permission.setNotificationsEnabled(true))

            var signedIn: User? = null
            val queued = ArrayDeque<Runnable>()
            val scheduled = mutableListOf<String>()
            var interruptEnqueue = stage == SaveStage.BEFORE_ROOM
            val restarted = DeepSourceWidgetProvider({ signedIn }, clock, Executor { queued.addLast(it) },
                awaitAccount = { account.also { signedIn = it } },
                enqueueSync = { _, uid ->
                    if (interruptEnqueue) {
                        interruptEnqueue = false
                        throw IllegalStateException("No se pudo programar la sincronización")
                    }
                    scheduled += uid
                }) { _, owner ->
                DeepSourceRepository(database, owner, clock)
            }
            val restored = WidgetTimer(account.id)
            assertEquals(save, restored.pendingSave(app, widget))
            val broadcasts = shadowOf(app).broadcastIntents.size
            restarted.onUpdate(app, manager, intArrayOf(widget))
            assertEquals(1, queued.size)
            queued.removeFirst().run()
            shadowOf(Looper.getMainLooper()).idle()
            val recover = shadowOf(app).broadcastIntents.drop(broadcasts).single {
                it.action == "cl.duoc.deepsource.widget.RECOVER"
            }
            restarted.onReceive(app, recover)
            restarted.onReceive(app, recover)
            assertEquals(1, queued.size)
            queued.removeFirst().run()
            shadowOf(Looper.getMainLooper()).idle()

            if (stage == SaveStage.BEFORE_ROOM) {
                assertEquals("paused", restored.status(app, widget))
                assertEquals(save, restored.pendingSave(app, widget))
                assertEquals(SyncState.PENDING.name, database.dao().findTimeEntry(save.id, account.id)?.syncState)
                assertTrue(scheduled.isEmpty())
                assertTrue(notifications.activeNotifications.isEmpty())
                restarted.onReceive(app, Intent(recover).setAction("cl.duoc.deepsource.widget.FINISH"))
                assertEquals(1, queued.size)
                queued.removeFirst().run()
                shadowOf(Looper.getMainLooper()).idle()
            }
            val expected = when (stage) {
                SaveStage.BEFORE_ROOM, SaveStage.PENDING -> SyncState.PENDING
                SaveStage.SYNCED -> SyncState.SYNCED
                SaveStage.REJECTED -> SyncState.REJECTED
                SaveStage.PURGED -> null
            }
            assertEquals(expected?.name, database.dao().findTimeEntry(save.id, account.id)?.syncState)
            assertEquals(if (expected == SyncState.PENDING) listOf(account.id) else emptyList<String>(), scheduled)
            assertNull(database.dao().findTimeEntry(save.id, "another-account"))
            if (stage == SaveStage.PURGED) {
                assertNull(database.dao().getProject(projectId))
                assertEquals("unconfirmed", restored.status(app, widget))
                assertEquals(save, restored.pendingSave(app, widget))
                assertTrue(notifications.activeNotifications.isEmpty())
                restarted.onReceive(app, Intent(recover).setAction("cl.duoc.deepsource.widget.FINISH"))
                assertTrue(queued.isEmpty())
                return
            }
            assertEquals(baseline + if (stage == SaveStage.REJECTED) 0 else 2,
                database.dao().getProject(projectId)?.registeredMinutes)
            if (stage == SaveStage.REJECTED) {
                assertEquals(taskBaseline + 2, database.dao().getTaskMinutes(task.id))
                assertEquals("rejected", restored.status(app, widget))
                assertEquals(save, restored.pendingSave(app, widget))
                assertTrue(notifications.activeNotifications.isEmpty())
                assertEquals("Registro rechazado",
                    host.getViewFor(widget).findViewById<TextView>(R.id.widget_timer_status).text.toString())
                restarted.onReceive(app, recover)
                restarted.onReceive(app, Intent(recover).setAction("cl.duoc.deepsource.widget.FINISH"))
                assertTrue(queued.isEmpty())
            } else {
                assertEquals(taskBaseline + 2, database.dao().getTaskMinutes(task.id))
                assertNull(restored.pendingSave(app, widget))
                assertNull(restored.project(app, widget))
                val alert = notifications.activeNotifications.single()
                val title = if (stage == SaveStage.SYNCED) "Horas registradas correctamente" else "Horas pendientes de sincronización"
                assertEquals(title, alert.notification.extras.getString(android.app.Notification.EXTRA_TITLE))
            }
        } finally {
            timer.clear(app, widget)
            notifications.cancelAll()
            permission.setNotificationsEnabled(false)
            database.close()
            app.deleteDatabase(databaseName)
        }
    }

    @Test
    fun legacySavingCanBeReviewedAndDiscardedWithoutCreatingAnEntry() {
        val manager = AppWidgetManager.getInstance(app)
        val host = shadowOf(manager)
        val widget = host.createWidget(DeepSourceWidgetProvider::class.java, R.layout.widget_deepsource)
        val timer = WidgetTimer(account.id)
        val executor = Executor { error("El borrador heredado no debe iniciar un guardado") }
        val provider = DeepSourceWidgetProvider({ account }, executor = executor)
        val preferences = app.getSharedPreferences(
            "deepsource_widget_timer_${DeepSourceDatabase.accountDatabaseName(account.id)}", 0)
        timer.select(app, widget, "project-1", "Atlas", 0)
        timer.setTask(app, widget, "task-1", "Tarea")
        preferences.edit().putString("$widget.status", "saving").putLong("$widget.accumulated", 65_000L).commit()
        timer.showList(app, widget)
        fun send(action: String) {
            provider.onReceive(app, Intent("cl.duoc.deepsource.widget.$action")
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget).putExtra("widget_account", account.id))
        }
        try {
            provider.onUpdate(app, manager, intArrayOf(widget))
            assertEquals("Revisar", host.getViewFor(widget).findViewById<TextView>(R.id.widget_pause).text.toString())
            send("BACK")
            assertEquals("Descartar", host.getViewFor(widget).findViewById<TextView>(R.id.widget_finish).text.toString())
            send("FINISH")
            send("REVIEW_SAVE")
            assertNotNull(shadowOf(app).nextStartedActivity)
            send("DISCARD_SAVE")
            send("DISCARD_SAVE")
            assertEquals(65_000L, timer.elapsed(app, widget))
            send("REVIEW_SAVE")
            assertEquals("Descartar", host.getViewFor(widget).findViewById<TextView>(R.id.widget_finish).text.toString())
            send("DISCARD_SAVE")
            val broadcasts = shadowOf(app).broadcastIntents.size
            assertTrue(host.getViewFor(widget).findViewById<View>(R.id.widget_finish).performClick())
            val confirm = shadowOf(app).broadcastIntents.drop(broadcasts).single {
                it.action == "cl.duoc.deepsource.widget.DISCARD_SAVE"
            }
            provider.onReceive(app, confirm)
            assertNull(timer.project(app, widget))
            timer.select(app, widget, "project-2", "Boreal", 0)
            provider.onReceive(app, confirm)
            assertEquals("project-2", timer.project(app, widget))
        } finally {
            timer.clear(app, widget)
        }
    }

    @Test
    fun catalogRefreshInvalidatesAProjectLookupThatAlreadyReadTheOldCatalog() = runBlocking {
        val manager = AppWidgetManager.getInstance(app)
        val widget = shadowOf(manager).createWidget(DeepSourceWidgetProvider::class.java, R.layout.widget_deepsource)
        val database = Room.inMemoryDatabaseBuilder(app, DeepSourceDatabase::class.java).build()
        val fixture = testRepository(database)
        val queued = ArrayDeque<Runnable>()
        val provider = DeepSourceWidgetProvider({ account }, executor = Executor { queued.addLast(it) }) { _, _ -> fixture }
        val timer = WidgetTimer(account.id)
        val main = shadowOf(Looper.getMainLooper())
        try {
            fixture.seedIfNeeded()
            provider.onReceive(app, Intent("cl.duoc.deepsource.widget.SELECT")
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget)
                .putExtra("widget_account", account.id).putExtra("widget_project_id", "project-1"))
            val lookup = queued.removeFirst()
            main.idle()
            val worker = thread { lookup.run() }
            val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
            while (main.isIdle && worker.isAlive && System.nanoTime() < deadline) Thread.sleep(5)
            try {
                assertFalse("La primera búsqueda debe haber publicado su resultado", main.isIdle)
                assertNull(timer.project(app, widget))
                database.dao().archiveProject("project-1")
                DeepSourceWidgetProvider.reconcileCatalog(app, account, fixture, { account }, {})
            } finally {
                val finishDeadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
                while (worker.isAlive && System.nanoTime() < finishDeadline) {
                    main.idle()
                    worker.join(10)
                }
            }
            assertFalse(worker.isAlive)
            assertNull(timer.project(app, widget))
        } finally {
            timer.clear(app, widget)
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
