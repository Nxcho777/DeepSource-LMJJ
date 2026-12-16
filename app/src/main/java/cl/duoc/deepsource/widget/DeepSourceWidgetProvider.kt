package cl.duoc.deepsource.widget

import android.app.PendingIntent
import android.app.AlarmManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.os.Bundle
import android.util.TypedValue
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import cl.duoc.deepsource.MainActivity
import cl.duoc.deepsource.ui.component.ProjectIcons
import cl.duoc.deepsource.R
import cl.duoc.deepsource.data.repository.DeepSourceRepository
import cl.duoc.deepsource.data.repository.WorklogWorker
import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.RegistrationDates
import cl.duoc.deepsource.navigation.AppDestination
import cl.duoc.deepsource.notification.AndroidTimeEntryNotifier
import java.time.Clock
import java.time.ZoneId
import kotlinx.coroutines.runBlocking

internal fun useExpandedWidgetTimer(context: Context, minWidth: Int, minHeight: Int): Boolean {
    val scale = context.resources.configuration.fontScale.coerceAtLeast(1f)
    return minWidth >= 280 * scale && minHeight >= 190 * scale
}
internal fun styleWidgetTimer(
    context: Context,
    views: RemoteViews,
    minWidth: Int,
    minHeight: Int,
    icon: Int,
    projectName: String,
    status: String
) {
    val fontScale = context.resources.configuration.fontScale.coerceAtLeast(1f)
    val expanded = useExpandedWidgetTimer(context, minWidth, minHeight)
    val compact = minHeight < 160 * fontScale || minWidth < 260 * fontScale
    val spacious = minHeight >= 235 * fontScale && minWidth >= 340 * fontScale
    val iconView = if (spacious) R.id.widget_selected_icon_spacious else R.id.widget_selected_icon
    val nameView = if (spacious) R.id.widget_selected_name_spacious else R.id.widget_selected_name
    listOf(
        R.id.widget_selected_icon to R.id.widget_selected_icon_spacious,
        R.id.widget_selected_name to R.id.widget_selected_name_spacious
    ).forEach { (compactView, spaciousView) ->
        views.setViewVisibility(compactView, if (spacious) View.GONE else View.VISIBLE)
        views.setViewVisibility(spaciousView, if (spacious) View.VISIBLE else View.GONE)
    }
    val density = context.resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    views.setViewPadding(R.id.widget_timer_root, dp(11), dp(if (compact) 2 else 5), dp(11), dp(if (compact) 3 else 6))
    views.setViewPadding(R.id.widget_clock_panel, dp(3), dp(2), dp(3), dp(2))
    if (expanded) {
        views.setViewPadding(R.id.widget_controls_panel, 0, 0, 0, 0)
        views.setViewPadding(R.id.widget_selected_project, dp(6), 0, dp(4), 0)
        views.setViewPadding(R.id.widget_task_select, dp(12), dp(5), dp(12), dp(5))
    }
    val projectTypographyExpanded = expanded && android.os.Build.VERSION.SDK_INT >= 26
    if (!projectTypographyExpanded) {
        views.setTextViewTextSize(nameView, TypedValue.COMPLEX_UNIT_SP,
            if (compact) 13f else if (expanded) 16f else if (spacious) 18f else 15f)
    }
    if (android.os.Build.VERSION.SDK_INT < 26) {
        views.setTextViewTextSize(R.id.widget_timer, TypedValue.COMPLEX_UNIT_SP, if (compact) 19f else if (expanded) 32f else 24f)
    }
    views.setTextViewTextSize(R.id.widget_timer_status, TypedValue.COMPLEX_UNIT_SP, if (compact) 8f else if (expanded) 10f else 9f)
    views.setTextViewTextSize(R.id.widget_task_name, TypedValue.COMPLEX_UNIT_SP,
        if (compact) 10f else if (spacious || expanded) 13f else 12f)
    val buttonText = if (minWidth < 275 * fontScale) 9f else if (spacious || expanded) 12f else 11f
    views.setTextViewTextSize(R.id.widget_start, TypedValue.COMPLEX_UNIT_SP, buttonText)
    views.setTextViewTextSize(R.id.widget_pause, TypedValue.COMPLEX_UNIT_SP, buttonText)
    views.setTextViewTextSize(R.id.widget_finish, TypedValue.COMPLEX_UNIT_SP, buttonText)
    views.setImageViewResource(iconView, icon)
    views.setTextViewText(nameView, projectName)
    views.setTextViewText(R.id.widget_timer_status,
        if (status in setOf("LISTO", "EN CURSO", "EN PAUSA")) "● $status" else status)
}

internal fun widgetAccount(context: Context): User? =
    (FirebaseAuthRepository.get(context).session.value as? Session.Verified)?.user

class DeepSourceWidgetProvider internal constructor(
    private val accountFor: (Context) -> User?,
    private val registrationClock: Clock = Clock.system(ZoneId.of("America/Santiago")),
    private val repositoryFor: (Context, User) -> DeepSourceRepository = { context, account ->
        DeepSourceRepository(DeepSourceDatabase.forAccount(context, account.id), account, registrationClock)
    }
) : AppWidgetProvider() {
    constructor() : this(::widgetAccount)
    companion object {
        private const val ACTION_SELECT = "cl.duoc.deepsource.widget.SELECT"
        private const val ACTION_OPEN_REGISTER = "cl.duoc.deepsource.widget.OPEN_REGISTER"
        private const val ACTION_NEXT_TASK = "cl.duoc.deepsource.widget.NEXT_TASK"
        private const val ACTION_OPEN_TASKS = "cl.duoc.deepsource.widget.OPEN_TASKS"
        private const val ACTION_PICK_TASK = "cl.duoc.deepsource.widget.PICK_TASK"
        private const val ACTION_CLOSE_TASKS = "cl.duoc.deepsource.widget.CLOSE_TASKS"
        private const val ACTION_START = "cl.duoc.deepsource.widget.START"
        private const val ACTION_PAUSE = "cl.duoc.deepsource.widget.PAUSE"
        private const val ACTION_FINISH = "cl.duoc.deepsource.widget.FINISH"
        private const val ACTION_BACK = "cl.duoc.deepsource.widget.BACK"
        private const val ACTION_AURORA_FRAME = "cl.duoc.deepsource.widget.AURORA_FRAME"
        private const val ACCOUNT = "widget_account"
        private var renderedUid: String? = null

        private const val AURORA_INTERVAL_MS = 60_000L

        private fun auroraAlarm(context: Context, widgetId: Int): PendingIntent {
            val intent = Intent(context, DeepSourceWidgetProvider::class.java).apply {
                action = ACTION_AURORA_FRAME
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                data = Uri.parse("deepsource://aurora/$widgetId")
            }
            return PendingIntent.getBroadcast(
                context, widgetId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun scheduleAurora(context: Context, widgetId: Int, running: Boolean) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pending = auroraAlarm(context, widgetId)
            alarm.cancel(pending)
            if (running) {
                // Non-wakeup, inexact alarm: may be delayed by Android/launcher.
                alarm.set(AlarmManager.ELAPSED_REALTIME,
                    SystemClock.elapsedRealtime() + AURORA_INTERVAL_MS, pending)
            }
        }


        fun requestRefresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context,DeepSourceWidgetProvider::class.java))
            val previous = renderedUid
            val current = widgetAccount(context)?.id
            if (previous != null && previous != current) {
                ids.forEach { WidgetTimer(previous).pause(context, it) }
            }
            renderedUid = current
            val account = widgetAccount(context)
            ids.forEach { id ->
                if (account?.role?.canRegisterTime != true) {
                    account?.let { WidgetTimer(it.id).pause(context, id) }
                    scheduleAurora(context, id, false)
                }
                updateWidget(context, manager, id, account)
            }
        }

        internal suspend fun reconcileCatalog(
            context: Context,
            account: User,
            repository: DeepSourceRepository,
            activeAccount: () -> User? = { widgetAccount(context) },
            render: () -> Unit = { requestRefresh(context) }
        ) {
            fun stillActive() = activeAccount()?.let { it.id == account.id && it.role == account.role } == true
            if (!stillActive()) return
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DeepSourceWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val visible = repository.getProjects().filterNot { it.archived || it.isCompleted }.map { it.id }.toSet()
            for (id in ids) {
                if (!stillActive()) return
                val timer = WidgetTimer(account.id)
                timer.pruneSavedSessions(context, id, visible)
                val project = timer.project(context, id) ?: continue
                val task = timer.taskId(context, id)
                val available = project in visible && (task == null || repository.getTasks(project).any { it.id == task })
                if (!stillActive()) return
                if (!available && timer.project(context, id) == project && timer.taskId(context, id) == task) {
                    timer.clear(context, id)
                    scheduleAurora(context, id, false)
                }
            }
            if (stillActive()) render()
        }

        private fun action(context: Context, widgetId: Int, kind: String, uid: String?): PendingIntent {
            val intent=Intent(context,DeepSourceWidgetProvider::class.java).apply {
                action=kind
                putExtra(ACCOUNT, uid)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,widgetId)
                data=Uri.parse("deepsource://timer/$widgetId/$kind/${Uri.encode(uid.orEmpty())}")
            }
            return PendingIntent.getBroadcast(context,widgetId*17+kind.hashCode(),intent,
                PendingIntent.FLAG_UPDATE_CURRENT or if (kind == ACTION_SELECT || kind == ACTION_PICK_TASK) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)
        }

        private fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int, account: User? = widgetAccount(context)) {
            val timer = WidgetTimer(account?.id)
            val selected=timer.project(context,widgetId)
            val detail=account?.role?.canRegisterTime == true && selected!=null && timer.isDetail(context,widgetId)
            // Dos layouts separados: Android nunca puede dibujar la lista detrás del reloj.
            val picking = detail && timer.isTaskPicker(context, widgetId) && timer.canPickTask(context, widgetId)
            val views=RemoteViews(context.packageName, when {
                picking -> R.layout.widget_deepsource_tasks
                detail -> {
                    val timerOptions = manager.getAppWidgetOptions(widgetId)
                    if (useExpandedWidgetTimer(context,
                            timerOptions.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250),
                            timerOptions.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 180)))
                        R.layout.widget_deepsource_timer_expanded
                    else R.layout.widget_deepsource_timer
                }
                else -> R.layout.widget_deepsource
            })

            if(picking) {
                val service = Intent(context, DeepSourceWidgetService::class.java).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                    putExtra(ACCOUNT, account?.id)
                    putExtra("widget_tasks_mode", true)
                    putExtra("widget_project_id", selected)
                    data = Uri.parse("deepsource://widget/tasks/$widgetId/${Uri.encode(account?.id.orEmpty())}/${Uri.encode(selected.orEmpty())}")
                }
                views.setRemoteAdapter(R.id.widget_task_list, service)
                views.setEmptyView(R.id.widget_task_list, R.id.widget_task_empty)
                views.setPendingIntentTemplate(R.id.widget_task_list, action(context, widgetId, ACTION_PICK_TASK, account?.id))
                views.setOnClickPendingIntent(R.id.widget_task_back, action(context, widgetId, ACTION_CLOSE_TASKS, account?.id))
                views.setTextViewText(R.id.widget_task_project, timer.name(context, widgetId))
            } else if(detail) {
                views.setOnClickPendingIntent(R.id.widget_back,action(context,widgetId,ACTION_BACK, account?.id))

                views.setOnClickPendingIntent(R.id.widget_start,action(context,widgetId,ACTION_START, account?.id))
                views.setOnClickPendingIntent(R.id.widget_pause,action(context,widgetId,ACTION_PAUSE, account?.id))
                views.setOnClickPendingIntent(R.id.widget_finish,action(context,widgetId,ACTION_FINISH, account?.id))
            } else {
                val service=Intent(context,DeepSourceWidgetService::class.java).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,widgetId)
                    putExtra(ACCOUNT, account?.id)
                    data=Uri.parse("deepsource://widget/projects/$widgetId/${Uri.encode(account?.id.orEmpty())}")
                }
                views.setRemoteAdapter(R.id.widget_projects,service)
                views.setEmptyView(R.id.widget_projects,R.id.widget_empty)
                views.setPendingIntentTemplate(R.id.widget_projects,action(context,widgetId,ACTION_SELECT, account?.id))
            }
            val home=Intent(context,MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_DESTINATION,AppDestination.Projects.route)
                action="cl.duoc.deepsource.action.OPEN_PROJECTS"
            }
            views.setOnClickPendingIntent(R.id.widget_header,PendingIntent.getActivity(context,10001,home,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            if (!detail) {
                val profileIntent = Intent(context, MainActivity::class.java).apply {
                    action = "cl.duoc.deepsource.action.OPEN_PROFILE"
                    putExtra(MainActivity.EXTRA_DESTINATION, AppDestination.Profile.route)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                views.setOnClickPendingIntent(
                    R.id.widget_more,
                    PendingIntent.getActivity(context, 10002, profileIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                )
            }
            if(detail && !picking) {
                val status=timer.status(context,widgetId)
                val elapsed=timer.elapsed(context,widgetId)
                // El fondo Aurora animado vive detrás del contenido en el XML,
                // igual que en la lista. No sustituirlo por un drawable estático.
                // Ajustar tipografía al tamaño que reporta el launcher.
                val options = manager.getAppWidgetOptions(widgetId)
                val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 180)
                val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
                val statusText = when (status) {
                    "running" -> "EN CURSO"
                    "paused" -> if (timer.saveFailed(context, widgetId)) "No se guardó.\nReintenta." else "EN PAUSA"
                    "saving" -> "Guardando…"
                    else -> "LISTO"
                }
                styleWidgetTimer(context, views, minWidth, minHeight,
                    ProjectIcons.resource(timer.iconIndex(context,widgetId)), timer.name(context,widgetId), statusText)
                views.setTextViewText(R.id.widget_task_name, timer.taskName(context,widgetId))
                val canPick = timer.canPickTask(context,widgetId)
                views.setViewVisibility(R.id.widget_task_arrow, if (canPick) View.VISIBLE else View.INVISIBLE)
                views.setOnClickPendingIntent(R.id.widget_task_select,
                    if (canPick) action(context,widgetId,ACTION_OPEN_TASKS,account?.id) else null)
                views.setContentDescription(R.id.widget_task_select,
                    if (canPick) "Seleccionar tarea" else "Tarea de la sesión actual")
                views.setChronometer(R.id.widget_timer,SystemClock.elapsedRealtime()-elapsed,null,status=="running")
                views.setViewVisibility(R.id.widget_timer_ring, if (status == "running") View.VISIBLE else View.GONE)
                views.setViewVisibility(R.id.widget_timer_ring_static, View.VISIBLE)
                views.setImageViewResource(R.id.widget_timer_ring_static,
                    if (status == "paused") R.drawable.widget_timer_ring_paused else R.drawable.widget_timer_ring_idle)
                views.setTextColor(R.id.widget_timer_status, when (status) {
                    "running" -> android.graphics.Color.parseColor("#29D5C9")
                    "paused" -> android.graphics.Color.parseColor("#D6AB68")
                    else -> android.graphics.Color.parseColor("#95AFBF")
                })
                val ready=status=="ready" || status=="saving"
                views.setViewVisibility(R.id.widget_start,if(ready) View.VISIBLE else View.GONE)
                views.setViewVisibility(R.id.widget_timer_actions,if(ready) View.GONE else View.VISIBLE)
                views.setTextViewText(R.id.widget_pause,if(status=="paused") "▶ Reanudar" else "Ⅱ Pausar")
                views.setInt(R.id.widget_pause,"setBackgroundResource",
                    if(status=="paused") R.drawable.widget_timer_button_resume else R.drawable.widget_timer_button_primary)
                views.setTextViewText(R.id.widget_finish,"■ Finalizar")
                if(status=="saving") views.setTextViewText(R.id.widget_start,"Guardando…")
            }
            manager.updateAppWidget(widgetId,views)
            if(picking) manager.notifyAppWidgetViewDataChanged(widgetId,R.id.widget_task_list)
            else if(!detail) manager.notifyAppWidgetViewDataChanged(widgetId,R.id.widget_projects)
        }
    }

    override fun onUpdate(context: Context,manager: AppWidgetManager,ids: IntArray) {
        val timer = WidgetTimer(accountFor(context)?.id)
        ids.forEach {
            updateWidget(context, manager, it, accountFor(context))
            scheduleAurora(context,it,
                timer.status(context,it) == "running" && timer.isDetail(context,it))
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        val timer = WidgetTimer(accountFor(context)?.id)
        super.onAppWidgetOptionsChanged(context, manager, appWidgetId, newOptions)
        updateWidget(context, manager, appWidgetId, accountFor(context))
        scheduleAurora(context,appWidgetId,
            timer.status(context,appWidgetId) == "running" && timer.isDetail(context,appWidgetId))
    }

    override fun onDeleted(context: Context,ids: IntArray) {
        val timer = WidgetTimer(accountFor(context)?.id)
        ids.forEach {
            scheduleAurora(context, it, false)
            timer.clear(context,it)
        }
    }

    override fun onDisabled(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        manager.getAppWidgetIds(ComponentName(context, DeepSourceWidgetProvider::class.java))
            .forEach { scheduleAurora(context, it, false) }
        super.onDisabled(context)
    }

    override fun onReceive(context: Context,intent: Intent) {
        super.onReceive(context,intent)
        val manager=AppWidgetManager.getInstance(context)
        if(intent.action==AppWidgetManager.ACTION_APPWIDGET_UPDATE) {
            val ids=intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS)
                ?:manager.getAppWidgetIds(ComponentName(context,DeepSourceWidgetProvider::class.java))
            ids.forEach { updateWidget(context, manager, it, accountFor(context)) }
            return
        }
        val id=intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,AppWidgetManager.INVALID_APPWIDGET_ID)
        if(id==AppWidgetManager.INVALID_APPWIDGET_ID) return
        val account = accountFor(context) ?: return
        val timer = WidgetTimer(account.id)
        if (intent.action == ACTION_AURORA_FRAME) {
            if (account.role.canRegisterTime && timer.status(context,id) == "running" && timer.isDetail(context,id)) {
                val prefs = context.getSharedPreferences("deepsource_widget_aurora", Context.MODE_PRIVATE)
                val next = (prefs.getInt("frame.$id", 0) + 1) % 4
                prefs.edit().putInt("frame.$id", next).apply()
                updateWidget(context, manager, id, accountFor(context))
                scheduleAurora(context,id,true)
            } else {
                scheduleAurora(context,id,false)
            }
            return
        }
        if (intent.getStringExtra(ACCOUNT) != account.id) return
        if (!account.role.canRegisterTime &&
            (intent.action != ACTION_SELECT || !intent.getBooleanExtra("widget_open_register", false))) return
        val repository = repositoryFor(context, account)
        fun stillActive() = accountFor(context)?.let { it.id == account.id && it.role == account.role } == true
        when(intent.action) {
            ACTION_SELECT -> {
                // Pulsar la fila abre RegisterTimeScreen; el botón abre el cronómetro del widget.
                if (intent.getBooleanExtra("widget_open_register", false)) {
                    val projectId = intent.getStringExtra("widget_project_id") ?: return
                    val open = Intent(context, MainActivity::class.java).apply {
                        action = "cl.duoc.deepsource.action.REGISTER_FROM_WIDGET"
                        putExtra(MainActivity.EXTRA_DESTINATION, AppDestination.RegisterTime.route)
                        putExtra(MainActivity.EXTRA_PROJECT_ID, projectId)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                    context.startActivity(open)
                    return
                }
                val projectId = intent.getStringExtra("widget_project_id") ?: return
                val pending = goAsync()
                Thread {
                    try {
                        val project = runBlocking { repository.getProjects().firstOrNull {
                            it.id == projectId && !it.archived && !it.isCompleted
                        } }
                        if (project != null && stillActive()) {
                            timer.selectOrRestore(context, id, project.id, project.name, project.iconIndex)
                        }
                    } finally {
                        updateWidget(context, manager, id, accountFor(context))
                        pending.finish()
                    }
                }.start()
                return
            }
            ACTION_OPEN_TASKS -> {
                if (!timer.isDetail(context,id) || !timer.canPickTask(context,id)) return
                timer.showTaskPicker(context,id,true)
            }
            ACTION_CLOSE_TASKS -> timer.showTaskPicker(context,id,false)
            ACTION_PICK_TASK -> {
                if (!timer.isDetail(context,id) || !timer.isTaskPicker(context,id) || !timer.canPickTask(context,id)) return
                val project = timer.project(context,id) ?: return
                if (intent.getStringExtra("widget_project_id") != project) return
                val taskId = intent.getStringExtra("widget_task_id") ?: return
                val pending = goAsync()
                Thread {
                    val chosen = try {
                        runBlocking { repository.getTasks(project).firstOrNull { it.id == taskId } }
                    } catch (error: Exception) {
                        Log.e("DeepSourceWidget", "No se pudo seleccionar la tarea", error)
                        null
                    }
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        try {
                            if (chosen != null && stillActive() && timer.project(context,id) == project &&
                                timer.isDetail(context,id) && timer.isTaskPicker(context,id) && timer.canPickTask(context,id)) {
                                timer.setTask(context,id,chosen.id,chosen.name)
                                timer.showTaskPicker(context,id,false)
                            }
                            updateWidget(context,manager,id,accountFor(context))
                        } finally {
                            pending.finish()
                        }
                    }
                }.start()
                return
            }
            ACTION_NEXT_TASK -> {
                if (timer.isTaskPicker(context,id)) return
                if (timer.status(context,id) == "running" || timer.status(context,id) == "saving" ||
                    timer.elapsed(context,id) > 0L) return
                val project = timer.project(context,id) ?: return
                val pending = goAsync()
                Thread {
                    try {
                        val tasks = runBlocking { repository.getTasks(project) }
                        if (stillActive() && tasks.isNotEmpty() && timer.project(context,id) == project && !timer.isTaskPicker(context,id) && timer.canPickTask(context,id)) {
                            val current = tasks.indexOfFirst { it.id == timer.taskId(context,id) }
                            val next = tasks[(current + 1) % tasks.size]
                            timer.setTask(context,id,next.id,next.name)
                        }
                    } catch (e: Exception) {
                        Log.e("DeepSourceWidget","No se pudieron cargar tareas",e)
                    } finally {
                        updateWidget(context, manager, id, accountFor(context))
                        pending.finish()
                    }
                }.start()
                return
            }
            ACTION_START -> {
                if (timer.isTaskPicker(context,id)) return
                if (timer.taskId(context,id) == null) {
                    val project = timer.project(context,id) ?: return
                    val pending = goAsync()
                    Thread {
                        try {
                            val tasks = runBlocking { repository.getTasks(project) }
                            val chosen = tasks.firstOrNull()
                            if (chosen != null && stillActive() && timer.project(context,id) == project && !timer.isTaskPicker(context,id) && timer.status(context,id) == "ready") {
                                timer.setTask(context,id,chosen.id,chosen.name)
                                timer.start(context,id)
                            }
                        } finally {
                            updateWidget(context, manager, id, accountFor(context))
                            pending.finish()
                        }
                    }.start()
                    return
                }
                timer.start(context,id)
            }
            ACTION_PAUSE -> if(timer.isTaskPicker(context,id)) return
                else if(timer.status(context,id)=="running") timer.pause(context,id)
                else timer.start(context,id)
            ACTION_BACK -> timer.showList(context,id)
            ACTION_FINISH -> {
                if(timer.isTaskPicker(context,id) || timer.status(context,id)=="saving") return
                val project=timer.project(context,id) ?: return
                val elapsed=timer.elapsed(context,id)
                timer.finish(context,id)
                updateWidget(context, manager, id, accountFor(context))
                val pendingResult=goAsync()
                Thread {
                    try {
                        // El modelo actual almacena minutos enteros; se redondea hacia arriba
                        // para no perder una sesión parcial de menos de un minuto.
                        val minutes=((elapsed+59999L)/60000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                        if(minutes>0) runBlocking {
                            check(stillActive()) { "La sesión del cronómetro cambió." }
                            if (repository.getUser(account.id) == null) repository.setAccount(account)
                            check(stillActive()) { "La sesión del cronómetro cambió." }
                            val entry = repository.addTimeEntry(project, account.id, minutes,
                                RegistrationDates(registrationClock).today.toString(), "Tiempo registrado desde widget", timer.taskId(context,id))
                            if (stillActive()) {
                                runCatching { WorklogWorker.schedule(context, account.id) }
                                runCatching {
                                    AndroidTimeEntryNotifier(context, ownerId = account.id)
                                        .notifySaved(entry, timer.name(context, id))
                                }
                            }
                        }
                        timer.clear(context,id)
                    } catch(e: Exception) {
                        Log.e("DeepSourceWidget","No se pudo guardar la sesión",e)
                        timer.restore(context,id)
                    } finally {
                        updateWidget(context, manager, id, accountFor(context))
                        pendingResult.finish()
                    }
                }.start()
                return
            }
            else -> return
        }
        updateWidget(context, manager, id, accountFor(context))
        scheduleAurora(context,id,
            timer.status(context,id) == "running" && timer.isDetail(context,id))
    }
}
