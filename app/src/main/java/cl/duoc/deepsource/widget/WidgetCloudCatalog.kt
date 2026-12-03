package cl.duoc.deepsource.widget

import android.content.Context
import cl.duoc.deepsource.domain.model.Project
import cl.duoc.deepsource.domain.model.ProjectTask
import org.json.JSONArray
import org.json.JSONObject

/** Snapshot for RemoteViews. No Supabase access tokens are written to disk. */
internal object WidgetCloudCatalog {
    private const val PREFS = "deepsource_widget_cloud_catalog"
    @Volatile private var activeToken: String? = null
    @Volatile private var tokenOwner: String? = null

    fun isCloudMode(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("cloud", false)

    @Synchronized
    fun publish(context: Context, userId: String, token: String, projects: List<Project>, tasks: List<ProjectTask>) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = prefs.getString("owner", null)
        if (previous != null && previous != userId) clearSelectedTimers(context)
        val projectArray = JSONArray()
        projects.forEach { p -> projectArray.put(JSONObject().apply {
            put("id", p.id); put("name", p.name); put("description", p.description)
            put("client", p.client); put("registered", p.registeredMinutes)
            put("total", p.totalMinutes); put("completed", p.isCompleted)
            put("icon", p.iconIndex); put("archived", p.archived)
        }) }
        val taskArray = JSONArray()
        tasks.forEach { t -> taskArray.put(JSONObject().apply {
            put("id", t.id); put("project", t.projectId); put("name", t.name)
            put("description", t.description); put("estimated", t.estimatedMinutes)
            put("archived", t.archived)
        }) }
        prefs.edit().putBoolean("cloud", true).putString("owner", userId)
            .putString("projects", projectArray.toString())
            .putString("tasks", taskArray.toString()).apply()
        tokenOwner = userId
        activeToken = token // Process memory only; never persist bearer credentials.
        DeepSourceWidgetProvider.requestRefresh(context)
    }

    fun token(context: Context): String? {
        val owner = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("owner", null)
        return if (owner != null && owner == tokenOwner) activeToken else null
    }

    fun projects(context: Context): List<Project> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("projects", "[]") ?: "[]"
        val array = JSONArray(raw)
        return (0 until array.length()).map { index -> array.getJSONObject(index).run {
            Project(getString("id"), getString("name"), optString("description"), optString("client"),
                optInt("registered"), optInt("total"), optBoolean("completed"),
                optInt("icon"), optBoolean("archived"))
        } }
    }

    fun tasks(context: Context, projectId: String): List<ProjectTask> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("tasks", "[]") ?: "[]"
        val array = JSONArray(raw)
        return (0 until array.length()).map { index -> array.getJSONObject(index).run {
            ProjectTask(getString("id"), getString("project"), getString("name"),
                optString("description"), optInt("estimated"), optBoolean("archived"))
        } }.filter { it.projectId == projectId && !it.archived }
    }

    @Synchronized
    fun clear(context: Context) {
        activeToken = null
        tokenOwner = null
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        clearSelectedTimers(context)
        DeepSourceWidgetProvider.requestRefresh(context)
    }

    private fun clearSelectedTimers(context: Context) {
        val manager = android.appwidget.AppWidgetManager.getInstance(context)
        val component = android.content.ComponentName(context, DeepSourceWidgetProvider::class.java)
        manager.getAppWidgetIds(component).forEach { WidgetTimer.clear(context, it) }
    }
}
