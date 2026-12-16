package cl.duoc.deepsource.widget

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import android.util.Log
import cl.duoc.deepsource.R
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.repository.DeepSourceRepository
import cl.duoc.deepsource.domain.model.ProjectTask
import cl.duoc.deepsource.domain.model.User
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

internal class TaskListFactory(
    private val context: Context,
    private val uid: String?,
    private val projectId: String?,
    private val widgetId: Int,
    private val pickerId: String?,
    private val accountFor: (Context) -> User? = ::widgetAccount,
    private val tasksFor: suspend (User, String) -> List<ProjectTask> = { account, project ->
        DeepSourceRepository(DeepSourceDatabase.forAccount(context, account.id), account).getTasks(project)
    }
) : RemoteViewsService.RemoteViewsFactory {
    private var tasks: List<Pair<String, String>> = emptyList()
    private val timer = WidgetTimer(uid)

    private fun allowed(): Boolean = uid != null && projectId != null && widgetId >= 0 &&
        accountFor(context)?.let { it.id == uid && it.role.canRegisterTime } == true &&
        timer.project(context,widgetId) == projectId && timer.isDetail(context,widgetId) &&
        pickerId != null && timer.pickerId(context, widgetId) == pickerId && timer.canPickTask(context, widgetId)

    override fun onCreate() = Unit
    override fun onDataSetChanged() {
        tasks = emptyList()
        val account = accountFor(context) ?: return
        val project = projectId ?: return
        if (account.id != uid || !allowed()) return
        try {
            val loaded = runBlocking(Dispatchers.IO) {
                tasksFor(account, project).map { it.id to it.name }
            }
            if (allowed()) tasks = loaded
        } catch (error: Exception) {
            Log.e("DeepSourceWidget", "Error cargando tareas del widget", error)
        }
    }
    override fun onDestroy() { tasks = emptyList() }
    override fun getCount(): Int = if (allowed()) tasks.size else 0
    override fun getViewAt(position: Int): RemoteViews? {
        if (!allowed()) return null
        val (id,name) = tasks.getOrNull(position) ?: return null
        val row = RemoteViews(context.packageName,R.layout.widget_task_row)
        val selected = timer.taskId(context,widgetId) == id
        row.setTextViewText(R.id.widget_task_row_name,name)
        row.setViewVisibility(R.id.widget_task_row_check,if (selected) View.VISIBLE else View.INVISIBLE)
        row.setInt(R.id.widget_task_row,"setBackgroundResource",
            if (selected) R.drawable.widget_task_row_selected else R.drawable.widget_task_row_background)
        row.setOnClickFillInIntent(R.id.widget_task_row,Intent().apply {
            putExtra("widget_project_id",projectId)
            putExtra("widget_task_id",id)
        })
        return row
    }
    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = position.toLong()
    override fun hasStableIds(): Boolean = false
}