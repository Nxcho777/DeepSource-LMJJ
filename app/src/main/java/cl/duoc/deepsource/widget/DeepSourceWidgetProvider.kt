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
import android.os.Handler
import android.os.Looper
import android.util.SizeF
import android.util.TypedValue
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.work.await
import cl.duoc.deepsource.MainActivity
import cl.duoc.deepsource.ui.component.ProjectIcons
import cl.duoc.deepsource.R
import cl.duoc.deepsource.data.repository.DeepSourceRepository
import cl.duoc.deepsource.data.repository.WorklogWorker
import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.domain.model.SyncState
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.RegistrationDates
import cl.duoc.deepsource.navigation.AppDestination
import cl.duoc.deepsource.notification.AndroidTimeEntryNotifier
import java.time.Clock
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

internal fun useExpandedWidgetTimer(context: Context, minWidth: Int, minHeight: Int): Boolean {
    val extraFontScale = (context.resources.configuration.fontScale - 1f).coerceAtLeast(0f)
    return minWidth >= 280 + 120 * extraFontScale && minHeight >= 216 + 120 * extraFontScale
}

internal fun sizedWidgetTimerViews(
    options: Bundle,
    render: (SizeF) -> RemoteViews
): RemoteViews {
    if (android.os.Build.VERSION.SDK_INT >= 31) {
        @Suppress("DEPRECATION")
        val reported = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
        val sizes = reported.orEmpty().filter { it.width > 0f && it.height > 0f }.distinct()
        if (sizes.size == 1) return render(sizes.single())
        if (sizes.size in 2..16) return RemoteViews(sizes.associateWith(render))
    }

    // Los límites de la API anterior corresponden a orientaciones distintas.
    val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0).takeIf { it > 0 } ?: 250
    val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0).takeIf { it > 0 } ?: 180
    val maxWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, minWidth).coerceAtLeast(minWidth)
    val maxHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, minHeight).coerceAtLeast(minHeight)
    val portrait = render(SizeF(minWidth.toFloat(), maxHeight.toFloat()))
    if (minWidth == maxWidth && minHeight == maxHeight) return portrait
    val landscape = render(SizeF(maxWidth.toFloat(), minHeight.toFloat()))
    return RemoteViews(landscape, portrait)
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
    val spacious = expanded && minWidth >= 340 + 120 * (fontScale - 1f)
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
    views.setViewPadding(R.id.widget_timer_root, dp(if (expanded) 11 else 2), dp(if (expanded) 5 else 1),
        dp(if (expanded) 11 else 2), dp(if (expanded) 6 else 1))
    views.setViewPadding(R.id.widget_clock_panel, dp(if (expanded) 3 else 0), dp(2), dp(if (expanded) 3 else 0), dp(2))
    if (expanded) {
        views.setViewPadding(R.id.widget_controls_panel, 0, 0, 0, 0)
        views.setViewPadding(R.id.widget_selected_project, dp(6), 0, dp(4), 0)
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            // Reserva espacio para dos líneas aunque Android aplique escalado no lineal a los sp.
            val height = 40f + 56f * (fontScale - 1f)
            views.setViewLayoutHeight(R.id.widget_selected_project, height, TypedValue.COMPLEX_UNIT_DIP)
        }
        views.setViewPadding(R.id.widget_task_select, dp(12), dp(5), dp(12), dp(5))
    }
    val projectTypographyExpanded = expanded && android.os.Build.VERSION.SDK_INT >= 26
    if (!projectTypographyExpanded && (expanded || android.os.Build.VERSION.SDK_INT < 26)) {
        views.setTextViewTextSize(nameView, TypedValue.COMPLEX_UNIT_SP,
            if (expanded) 16f else 11f / fontScale)
    }
    if (android.os.Build.VERSION.SDK_INT < 26) {
        views.setTextViewTextSize(R.id.widget_timer, TypedValue.COMPLEX_UNIT_SP, if (expanded) 32f else 13f / fontScale)
    }
    if (expanded || android.os.Build.VERSION.SDK_INT < 26) {
        views.setTextViewTextSize(R.id.widget_timer_status, TypedValue.COMPLEX_UNIT_SP, if (expanded) 10f else 8f / fontScale)
        views.setTextViewTextSize(R.id.widget_task_name, TypedValue.COMPLEX_UNIT_SP, if (expanded) 13f else 11f / fontScale)
        val buttonText = if (expanded) 12f else 10f / fontScale
        for (button in listOf(R.id.widget_start, R.id.widget_pause, R.id.widget_finish)) {
            views.setTextViewTextSize(button, TypedValue.COMPLEX_UNIT_SP, buttonText)
        }
    }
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
    private val executor: Executor = Dispatchers.IO.asExecutor(),
    private val awaitAccount: (suspend (Context) -> User?)? = null,
    private val enqueueSync: suspend (Context, String) -> Unit = { context, uid ->
        WorklogWorker.schedule(context, uid).await()
    },
    private val repositoryFor: (Context, User) -> DeepSourceRepository = { context, account ->
        DeepSourceRepository(DeepSourceDatabase.forAccount(context, account.id), account, registrationClock)
    }
) : AppWidgetProvider() {
    constructor() : this(::widgetAccount, awaitAccount = { context ->
        withTimeoutOrNull(4_000) {
            val session = FirebaseAuthRepository.get(context).session.first { it != Session.Loading }
            (session as? Session.Verified)?.user
        }
    })
    companion object {
        private const val ACTION_SELECT = "cl.duoc.deepsource.widget.SELECT"
        private const val ACTION_OPEN_REGISTER = "cl.duoc.deepsource.widget.OPEN_REGISTER"
        private const val ACTION_NEXT_TASK = "cl.duoc.deepsource.widget.NEXT_TASK"
        private const val ACTION_OPEN_TASKS = "cl.duoc.deepsource.widget.OPEN_TASKS"
        private const val ACTION_PICK_TASK = "cl.duoc.deepsource.widget.PICK_TASK"
        private const val ACTION_CLOSE_TASKS = "cl.duoc.deepsource.widget.CLOSE_TASKS"
        private const val ACTION_START = "cl.duoc.deepsource.widget.START"
        private const val ACTION_PAUSE = "cl.duoc.deepsource.widget.PAUSE"
        private const val ACTION_RECOVER = "cl.duoc.deepsource.widget.RECOVER"
        private const val ACTION_REVIEW_SAVE = "cl.duoc.deepsource.widget.REVIEW_SAVE"
        private const val ACTION_DISCARD_SAVE = "cl.duoc.deepsource.widget.DISCARD_SAVE"
        private const val ACTION_FINISH = "cl.duoc.deepsource.widget.FINISH"
        private const val ACTION_BACK = "cl.duoc.deepsource.widget.BACK"
        private const val ACTION_AURORA_FRAME = "cl.duoc.deepsource.widget.AURORA_FRAME"
        private const val ACCOUNT = "widget_account"
        private const val PICKER = "widget_picker"
        private const val DISCARD = "widget_discard"
        private const val TASK_PROJECT = "widget_project_id"
        private const val TASK_ID = "widget_task_id"
        private const val WIDGET_NOTE = "Tiempo registrado desde widget"
        private val main = Handler(Looper.getMainLooper())
        // Receiver callbacks and asynchronous completions share the main thread.
        private val transitions = mutableMapOf<Int, Any>()
        private val saves = mutableSetOf<Pair<Int, String>>()
        private val discardConfirmations = mutableMapOf<Pair<Int, String>, String>()
        private var catalogRevision = 0L
        private var renderedAccount: User? = null

        private const val AURORA_INTERVAL_MS = 60_000L

        private enum class SaveResult { STORED, REJECTED, INVALID_DRAFT, UNCONFIRMED }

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
            if (Looper.myLooper() != main.looper) {
                main.post { requestRefresh(context.applicationContext) }
                return
            }
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DeepSourceWidgetProvider::class.java))
            val previous = renderedAccount
            val account = widgetAccount(context)
            if (previous?.id != account?.id || previous?.role != account?.role) {
                transitions.clear()
                discardConfirmations.clear()
                previous?.let { ids.forEach { id -> WidgetTimer(it.id).pause(context, id) } }
            }
            renderedAccount = account
            ids.forEach { id ->
                if (account?.role?.canRegisterTime != true) {
                    account?.let { WidgetTimer(it.id).pause(context, id) }
                    scheduleAurora(context, id, false)
                }
                updateWidget(context, manager, id, account)
                recoverInterruptedSave(context, id, account)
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
            val revision = withContext(Dispatchers.Main.immediate) {
                if (stillActive()) ++catalogRevision else null
            } ?: return
            val visible = repository.getProjects().filterNot { it.archived || it.isCompleted }.map { it.id }.toSet()
            for (id in ids) {
                if (!stillActive()) return
                val timer = WidgetTimer(account.id)
                withContext(Dispatchers.Main.immediate) {
                    if (stillActive() && revision == catalogRevision) timer.pruneSavedSessions(context, id, visible)
                }
                val project = timer.project(context, id) ?: continue
                val task = timer.taskId(context, id)
                val available = project in visible && (task == null || repository.getTasks(project).any { it.id == task })
                withContext(Dispatchers.Main.immediate) {
                    if (stillActive() && revision == catalogRevision && !available && timer.project(context, id) == project &&
                        timer.taskId(context, id) == task && timer.status(context, id) != "saving" &&
                        !timer.hasPendingSave(context, id) && !timer.needsSaveReview(context, id)) {
                        transitions.remove(id)
                        timer.clear(context, id)
                        scheduleAurora(context, id, false)
                    }
                }
            }
            if (stillActive()) render()
        }

        private fun action(context: Context, widgetId: Int, kind: String, uid: String?, token: String? = null): PendingIntent {
            val intent=Intent(context,DeepSourceWidgetProvider::class.java).apply {
                action=kind
                putExtra(ACCOUNT, uid)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,widgetId)
                if (token != null) putExtra(if (kind == ACTION_DISCARD_SAVE) DISCARD else PICKER, token)
                data=Uri.parse("deepsource://timer/$widgetId/$kind/${Uri.encode(uid.orEmpty())}/${token.orEmpty()}")
            }
            return PendingIntent.getBroadcast(context,widgetId*17+kind.hashCode(),intent,
                PendingIntent.FLAG_UPDATE_CURRENT or if (kind == ACTION_SELECT || kind == ACTION_PICK_TASK) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)
        }

        private fun recoverInterruptedSave(context: Context, id: Int, account: User?) {
            if (account?.role?.canRegisterTime != true || (id to account.id) in saves) return
            val timer = WidgetTimer(account.id)
            if (timer.status(context, id) == "saving" && timer.hasPendingSave(context, id)) {
                action(context, id, ACTION_RECOVER, account.id).send()
            }
        }

        private fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int, account: User? = widgetAccount(context)) {
            val timer = WidgetTimer(account?.id)
            val selected=timer.project(context,widgetId)
            val review = timer.needsSaveReview(context, widgetId)
            val detail = account?.role?.canRegisterTime == true && selected != null &&
                (timer.isDetail(context, widgetId) || review)
            // Dos layouts separados: Android nunca puede dibujar la lista detrás del reloj.
            val picker = timer.pickerId(context, widgetId)?.takeIf { detail && timer.canPickTask(context, widgetId) }
            val home=Intent(context,MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_DESTINATION,AppDestination.Projects.route)
                action="cl.duoc.deepsource.action.OPEN_PROJECTS"
            }
            val openProjects = PendingIntent.getActivity(context, 10001, home,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            fun openProfile(): PendingIntent {
                val profileIntent = Intent(context, MainActivity::class.java).apply {
                    action = "cl.duoc.deepsource.action.OPEN_PROFILE"
                    putExtra(MainActivity.EXTRA_DESTINATION, AppDestination.Profile.route)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                return PendingIntent.getActivity(context, 10002, profileIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }

            if (detail && picker == null) {
                val views = sizedWidgetTimerViews(manager.getAppWidgetOptions(widgetId)) { size ->
                    val width = size.width.roundToInt()
                    val height = size.height.roundToInt()
                    val expanded = useExpandedWidgetTimer(context, width, height)
                    val layout = if (expanded) R.layout.widget_deepsource_timer_expanded else R.layout.widget_deepsource_timer
                    val views = RemoteViews(context.packageName, layout)
                    views.setOnClickPendingIntent(R.id.widget_header, openProjects)
                    views.setOnClickPendingIntent(R.id.widget_back, action(context, widgetId,
                        if (review) ACTION_REVIEW_SAVE else ACTION_BACK, account?.id))
                    if (expanded) views.setOnClickPendingIntent(R.id.widget_more, openProfile())
                    val status=timer.status(context,widgetId)
                    val elapsed=timer.elapsed(context,widgetId)
                    // El fondo Aurora animado vive detrás del contenido en el XML,
                    // igual que en la lista. No sustituirlo por un drawable estático.
                    val saving = account?.id?.let { (widgetId to it) in saves } == true
                    val pendingSave = timer.hasPendingSave(context, widgetId)
                    val discardToken = account?.id?.let { discardConfirmations[widgetId to it] }
                    val statusText = when {
                        discardToken != null -> "¿Descartar borrador?"
                        status == "rejected" -> "Registro rechazado"
                        review -> "Sin confirmar"
                        status == "running" -> "EN CURSO"
                        status == "paused" && timer.saveFailed(context, widgetId) ->
                            if (expanded) "No se guardó.\nReintenta." else "Error de guardado"
                        status == "paused" -> "EN PAUSA"
                        status == "saving" && saving -> "Guardando…"
                        status == "saving" -> "Guardado pendiente"
                        else -> "LISTO"
                    }
                    styleWidgetTimer(context, views, width, height,
                        ProjectIcons.resource(timer.iconIndex(context,widgetId)), timer.name(context,widgetId), statusText)
                    views.setTextViewText(R.id.widget_task_name, timer.taskName(context,widgetId))
                    val canPick = timer.canPickTask(context,widgetId)
                    views.setViewVisibility(R.id.widget_task_arrow, if (canPick) View.VISIBLE else View.INVISIBLE)
                    views.setOnClickPendingIntent(R.id.widget_task_select,
                        if (canPick) action(context,widgetId,ACTION_OPEN_TASKS,account?.id) else null)
                    views.setContentDescription(R.id.widget_task_select,
                        if (canPick) "Seleccionar tarea: " + timer.taskName(context, widgetId) else "Tarea: " + timer.taskName(context, widgetId))
                    views.setChronometer(R.id.widget_timer,SystemClock.elapsedRealtime()-elapsed,null,status=="running")
                    views.setViewVisibility(R.id.widget_timer_ring, if (status == "running") View.VISIBLE else View.GONE)
                    views.setViewVisibility(R.id.widget_timer_ring_static, View.VISIBLE)
                    views.setImageViewResource(R.id.widget_timer_ring_static,
                        if (status == "paused") R.drawable.widget_timer_ring_paused else R.drawable.widget_timer_ring_idle)
                    views.setTextColor(R.id.widget_timer_status, when (status) {
                        "running" -> android.graphics.Color.parseColor("#29D5C9")
                        "rejected" -> android.graphics.Color.parseColor("#FF8585")
                        "paused", "unconfirmed" -> android.graphics.Color.parseColor("#D6AB68")
                        else -> android.graphics.Color.parseColor("#95AFBF")
                    })
                    val ready = !review && (status == "ready" || status == "saving" || pendingSave)
                    val retry = pendingSave && !review
                    views.setViewVisibility(R.id.widget_start, if (ready) View.VISIBLE else View.GONE)
                    views.setViewVisibility(R.id.widget_timer_actions, if (ready) View.GONE else View.VISIBLE)
                    views.setTextViewText(R.id.widget_start, when {
                        saving -> "Guardando…"
                        retry -> "Reintentar"
                        expanded -> "▶ Iniciar"
                        else -> "Iniciar"
                    })
                    views.setOnClickPendingIntent(R.id.widget_start, action(context, widgetId,
                        if (retry) ACTION_FINISH else ACTION_START, account?.id))
                    views.setOnClickPendingIntent(R.id.widget_pause, action(context, widgetId,
                        if (review) ACTION_REVIEW_SAVE else ACTION_PAUSE, account?.id))
                    views.setOnClickPendingIntent(R.id.widget_finish, action(context, widgetId,
                        if (review) ACTION_DISCARD_SAVE else ACTION_FINISH, account?.id, discardToken))
                    views.setTextViewText(R.id.widget_pause, when {
                        discardToken != null -> "Cancelar"
                        review -> "Revisar"
                        status == "paused" -> if (expanded) "▶ Reanudar" else "Reanudar"
                        expanded -> "Ⅱ Pausar"
                        else -> "Pausar"
                    })
                    views.setInt(R.id.widget_pause, "setBackgroundResource", when {
                        discardToken != null -> R.drawable.widget_timer_button_secondary
                        status == "paused" -> R.drawable.widget_timer_button_resume
                        else -> R.drawable.widget_timer_button_primary
                    })
                    views.setTextColor(R.id.widget_pause, android.graphics.Color.parseColor(
                        if (discardToken != null) "#BAC6E1" else "#082A32"))
                    views.setInt(R.id.widget_finish, "setBackgroundResource", when {
                        discardToken != null -> R.drawable.widget_timer_button_discard_confirm
                        review -> R.drawable.widget_timer_button_discard
                        else -> R.drawable.widget_timer_button_secondary
                    })
                    views.setTextColor(R.id.widget_finish, android.graphics.Color.parseColor(when {
                        discardToken != null -> "#30090A"
                        review -> "#FF8585"
                        else -> "#F4FAFF"
                    }))
                    views.setTextViewText(R.id.widget_finish, when {
                        discardToken != null -> "Confirmar"
                        review -> "Descartar"
                        expanded -> "■ Finalizar"
                        else -> "Finalizar"
                    })
                    views
                }
                manager.updateAppWidget(widgetId, views)
                return
            }

            val views = RemoteViews(context.packageName,
                if (picker != null) R.layout.widget_deepsource_tasks else R.layout.widget_deepsource)
            if (picker != null) {
                val service = Intent(context, DeepSourceWidgetService::class.java).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                    putExtra(ACCOUNT, account?.id)
                    putExtra("widget_tasks_mode", true)
                    putExtra(TASK_PROJECT, selected)
                    putExtra(PICKER, picker)
                    data = Uri.parse("deepsource://widget/tasks/$widgetId/${Uri.encode(account?.id.orEmpty())}/${Uri.encode(selected.orEmpty())}/$picker")
                }
                views.setRemoteAdapter(R.id.widget_task_list, service)
                views.setEmptyView(R.id.widget_task_list, R.id.widget_task_empty)
                views.setPendingIntentTemplate(R.id.widget_task_list, action(context, widgetId, ACTION_PICK_TASK, account?.id, picker))
                views.setOnClickPendingIntent(R.id.widget_task_back, action(context, widgetId, ACTION_CLOSE_TASKS, account?.id, picker))
                views.setTextViewText(R.id.widget_task_project, timer.name(context, widgetId))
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
            views.setOnClickPendingIntent(R.id.widget_header, openProjects)
            if (!detail) views.setOnClickPendingIntent(R.id.widget_more, openProfile())
            manager.updateAppWidget(widgetId, views)
            if (picker != null) manager.notifyAppWidgetViewDataChanged(widgetId,R.id.widget_task_list)
            else if(!detail) manager.notifyAppWidgetViewDataChanged(widgetId,R.id.widget_projects)
        }
    }

    override fun onUpdate(context: Context,manager: AppWidgetManager,ids: IntArray) {
        val account = accountFor(context)
        renderUpdatedWidgets(context, manager, ids, account)
        val await = awaitAccount
        if (account == null && await != null && ids.isNotEmpty()) {
            runWidgetTask({ runBlocking { await(context) } }) { result ->
                val active = accountFor(context)
                if (active != null && result.getOrNull()?.id == active.id) {
                    val live = manager.getAppWidgetIds(ComponentName(context, DeepSourceWidgetProvider::class.java)).toSet()
                    renderUpdatedWidgets(context, manager, ids.filter { it in live }.toIntArray(), active)
                }
            }
        }
    }

    private fun renderUpdatedWidgets(context: Context, manager: AppWidgetManager, ids: IntArray, account: User?) {
        val timer = WidgetTimer(account?.id)
        ids.forEach {
            updateWidget(context, manager, it, account)
            scheduleAurora(context, it, account?.role?.canRegisterTime == true &&
                timer.status(context, it) == "running" && timer.isDetail(context, it))
            recoverInterruptedSave(context, it, account)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, manager, appWidgetId, newOptions)
        onUpdate(context, manager, intArrayOf(appWidgetId))
    }

    override fun onDeleted(context: Context,ids: IntArray) {
        val timer = WidgetTimer(accountFor(context)?.id)
        ids.forEach {
            transitions.remove(it)
            discardConfirmations.keys.removeAll { key -> key.first == it }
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

    private fun <T> runWidgetTask(work: () -> T, complete: (Result<T>) -> Unit) {
        val pending = goAsync()
        executor.execute {
            val result = runCatching(work)
            main.post {
                try {
                    complete(result)
                } finally {
                    pending?.finish()
                }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
        val manager = AppWidgetManager.getInstance(context)
        val account = accountFor(context) ?: run {
            if (intent.hasExtra(ACCOUNT) || intent.action == ACTION_AURORA_FRAME) {
                onUpdate(context, manager, intArrayOf(id))
            }
            return
        }
        val timer = WidgetTimer(account.id)

        fun stillActive() = accountFor(context)?.let { it.id == account.id && it.role == account.role } == true
        fun render() {
            val active = accountFor(context)
            val activeTimer = WidgetTimer(active?.id)
            updateWidget(context, manager, id, active)
            scheduleAurora(context, id, active?.role?.canRegisterTime == true &&
                activeTimer.status(context, id) == "running" && activeTimer.isDetail(context, id))
        }

        if (intent.action == ACTION_AURORA_FRAME) {
            if (account.role.canRegisterTime) render() else scheduleAurora(context, id, false)
            return
        }
        if (intent.getStringExtra(ACCOUNT) != account.id) return
        val openRegister = intent.action == ACTION_SELECT && intent.getBooleanExtra("widget_open_register", false)
        if (!account.role.canRegisterTime && !openRegister) return
        val project = timer.project(context, id)
        val key = id to account.id

        fun <T> load(lookup: suspend (DeepSourceRepository) -> T, apply: (T) -> Unit) {
            val ticket = Any()
            transitions[id] = ticket
            val pending = goAsync()
            val initialRevision = catalogRevision
            executor.execute {
                try {
                    runBlocking {
                        var revision = initialRevision
                        while (true) {
                            val result = runCatching { lookup(repositoryFor(context, account)) }
                            revision = withContext(Dispatchers.Main.immediate) {
                                when {
                                    transitions[id] !== ticket -> null
                                    !stillActive() -> {
                                        transitions.remove(id)
                                        null
                                    }
                                    revision != catalogRevision -> catalogRevision
                                    else -> {
                                        transitions.remove(id)
                                        result.onSuccess(apply).onFailure { Log.e("DeepSourceWidget", "Error al actualizar el widget", it) }
                                        render()
                                        null
                                    }
                                }
                            } ?: break
                        }
                    }
                } finally {
                    pending?.finish()
                }
            }
        }

        when (intent.action) {
            ACTION_SELECT -> {
                val selected = intent.getStringExtra(TASK_PROJECT) ?: return
                if (openRegister) {
                    val open = Intent(context, MainActivity::class.java).apply {
                        action = "cl.duoc.deepsource.action.REGISTER_FROM_WIDGET"
                        putExtra(MainActivity.EXTRA_DESTINATION, AppDestination.RegisterTime.route)
                        putExtra(MainActivity.EXTRA_PROJECT_ID, selected)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                    context.startActivity(open)
                    return
                }
                load({ repo -> repo.getProjects().firstOrNull { it.id == selected && !it.archived && !it.isCompleted } }) {
                    if (it != null) timer.selectOrRestore(context, id, it.id, it.name, it.iconIndex)
                }
                return
            }
            ACTION_OPEN_TASKS -> {
                if (!timer.isDetail(context, id) || !timer.canPickTask(context, id) || timer.isTaskPicker(context, id)) return
                transitions.remove(id)
                timer.showTaskPicker(context, id, true)
            }
            ACTION_CLOSE_TASKS -> {
                val picker = timer.pickerId(context, id) ?: return
                if (intent.getStringExtra(PICKER) != picker) return
                transitions.remove(id)
                timer.showTaskPicker(context, id, false)
            }
            ACTION_PICK_TASK -> {
                val picker = timer.pickerId(context, id) ?: return
                if (project == null || intent.getStringExtra(PICKER) != picker ||
                    intent.getStringExtra(TASK_PROJECT) != project || !timer.canPickTask(context, id)) return
                val taskId = intent.getStringExtra(TASK_ID) ?: return
                load({ repo -> repo.getTasks(project).firstOrNull { it.id == taskId } }) {
                    if (it != null && timer.project(context, id) == project && timer.pickerId(context, id) == picker &&
                        timer.isDetail(context, id) && timer.canPickTask(context, id)) {
                        timer.setTask(context, id, it.id, it.name)
                        timer.showTaskPicker(context, id, false)
                    }
                }
                return
            }
            ACTION_NEXT_TASK -> {
                if (project == null || timer.isTaskPicker(context, id) || !timer.canPickTask(context, id)) return
                load({ repo -> repo.getTasks(project) }) { tasks ->
                    if (tasks.isNotEmpty() && timer.project(context, id) == project && timer.canPickTask(context, id)) {
                        val next = tasks[(tasks.indexOfFirst { it.id == timer.taskId(context, id) } + 1) % tasks.size]
                        timer.setTask(context, id, next.id, next.name)
                    }
                }
                return
            }
            ACTION_START -> {
                if (project == null || timer.isTaskPicker(context, id) || timer.hasPendingSave(context, id)) return
                if (timer.taskId(context, id) == null) {
                    load({ repo -> repo.getTasks(project).firstOrNull() }) {
                        if (it != null && timer.project(context, id) == project && timer.canPickTask(context, id)) {
                            timer.setTask(context, id, it.id, it.name)
                            timer.start(context, id)
                        }
                    }
                    return
                }
                transitions.remove(id)
                timer.start(context, id)
            }
            ACTION_PAUSE -> {
                if (timer.isTaskPicker(context, id) || timer.hasPendingSave(context, id)) return
                transitions.remove(id)
                when (timer.status(context, id)) {
                    "running" -> timer.pause(context, id)
                    "paused" -> timer.start(context, id)
                }
            }
            ACTION_BACK -> {
                discardConfirmations.remove(key)
                transitions.remove(id)
                timer.showList(context, id)
            }
            ACTION_REVIEW_SAVE -> {
                if (project == null || !timer.needsSaveReview(context, id)) return
                if (discardConfirmations.remove(key) == null) {
                    context.startActivity(Intent(context, MainActivity::class.java).apply {
                        putExtra(MainActivity.EXTRA_DESTINATION, AppDestination.Projects.route)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    })
                }
            }
            ACTION_DISCARD_SAVE -> {
                if (project == null || !timer.needsSaveReview(context, id)) return
                val token = intent.getStringExtra(DISCARD)
                if (token == null) {
                    discardConfirmations.getOrPut(key) { UUID.randomUUID().toString() }
                } else {
                    if (discardConfirmations[key] != token) return
                    discardConfirmations.remove(key)
                    transitions.remove(id)
                    timer.clear(context, id, durable = true)
                }
            }
            ACTION_FINISH, ACTION_RECOVER -> {
                if (project == null || timer.isTaskPicker(context, id)) return
                if (intent.action == ACTION_RECOVER &&
                    (timer.status(context, id) != "saving" || !timer.hasPendingSave(context, id))) return
                if (key in saves || timer.needsSaveReview(context, id)) return
                if (timer.status(context, id) == "ready" && !timer.hasPendingSave(context, id)) return
                transitions.remove(id)
                val date = RegistrationDates(registrationClock).today.toString()
                val retry = timer.hasPendingSave(context, id)
                val save = timer.finish(context, id, date)
                if (save == null) {
                    render()
                    return
                }
                saves.add(key)
                val projectName = timer.name(context, id)
                render()
                runWidgetTask({
                    val minutes = ((save.elapsed + 59_999L) / 60_000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    if (minutes == 0) SaveResult.STORED else runBlocking {
                        check(stillActive()) { "La sesión del cronómetro cambió." }
                        val repository = repositoryFor(context, account)
                        if (repository.getUser(account.id) == null) repository.setAccount(account)
                        check(stillActive()) { "La sesión del cronómetro cambió." }
                        val entry = try {
                            repository.addTimeEntry(save.project, account.id, minutes, save.date, WIDGET_NOTE, save.task, save.id)
                        } catch (invalid: IllegalArgumentException) {
                            Log.w("DeepSourceWidget", "Registro del widget no disponible", invalid)
                            // En una recuperación la fila local pudo depurarse después de un envío.
                            return@runBlocking if (retry) SaveResult.UNCONFIRMED else SaveResult.INVALID_DRAFT
                        }
                        if (entry.syncState == SyncState.REJECTED) return@runBlocking SaveResult.REJECTED
                        if (entry.syncState == SyncState.PENDING) {
                            check(stillActive()) { "La sesión del cronómetro cambió." }
                            enqueueSync(context, account.id)
                        }
                        if (stillActive()) runCatching {
                            val notifier = AndroidTimeEntryNotifier(context, ownerId = account.id)
                            if (entry.syncState == SyncState.PENDING) notifier.notifyQueued(entry, projectName)
                            else notifier.notifySaved(entry, projectName)
                        }
                        SaveResult.STORED
                    }
                }) { result ->
                    saves.remove(key)
                    if (timer.pendingSave(context, id)?.id == save.id) {
                        result.onSuccess { saved ->
                            when (saved) {
                                SaveResult.STORED -> timer.clear(context, id)
                                SaveResult.REJECTED -> timer.requireSaveReview(context, id, rejected = true)
                                SaveResult.UNCONFIRMED -> timer.requireSaveReview(context, id, rejected = false)
                                SaveResult.INVALID_DRAFT -> timer.restore(context, id, discardOperation = true)
                            }
                        }.onFailure {
                            Log.e("DeepSourceWidget", "No se pudo guardar la sesión", it)
                            if (stillActive()) timer.restore(context, id)
                        }
                    }
                    render()
                }
                return
            }
            else -> return
        }
        render()
    }
}
