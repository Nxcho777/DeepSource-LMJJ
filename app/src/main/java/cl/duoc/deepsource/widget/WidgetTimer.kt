package cl.duoc.deepsource.widget

import android.content.Context
import android.os.SystemClock
import java.util.UUID

internal class WidgetTimer(uid: String?) {
    private val accountKey = uid?.let { cl.duoc.deepsource.data.local.DeepSourceDatabase.accountDatabaseName(it) } ?: "signed-out"
    private fun prefs(context: Context) = context.getSharedPreferences("deepsource_widget_timer_$accountKey", Context.MODE_PRIVATE)
    private fun key(id: Int, name: String) = "$id.$name"
    fun isDetail(context: Context,id: Int) = prefs(context).getBoolean(key(id,"detail"),false)
    fun pickerId(context: Context, id: Int): String? = prefs(context).getString(key(id, "pickerId"), null)
    fun isTaskPicker(context: Context, id: Int) = pickerId(context, id) != null
    fun showTaskPicker(context: Context, id: Int, show: Boolean) {
        val edit = prefs(context).edit()
        if (show) edit.putString(key(id, "pickerId"), UUID.randomUUID().toString())
        else edit.remove(key(id, "pickerId"))
        edit.apply()
    }
    fun canPickTask(context: Context, id: Int) = project(context,id) != null &&
        status(context,id) == "ready" && elapsed(context,id) == 0L
    fun showDetail(context: Context,id: Int) { prefs(context).edit().putBoolean(key(id,"detail"),true).remove(key(id,"pickerId")).apply() }
    fun showList(context: Context,id: Int) { prefs(context).edit().putBoolean(key(id,"detail"),false).remove(key(id,"pickerId")).apply() }
    fun project(context: Context, id: Int) = prefs(context).getString(key(id,"project"), null)
    fun taskId(context: Context, id: Int) = prefs(context).getString(key(id, "taskId"), null)
    fun taskName(context: Context, id: Int) = prefs(context).getString(key(id, "taskName"), "Seleccionar tarea") ?: "Seleccionar tarea"
    fun setTask(context: Context, id: Int, taskId: String, name: String) {
        prefs(context).edit().putString(key(id, "taskId"), taskId).putString(key(id, "taskName"), name).apply()
    }
    fun iconIndex(context: Context,id: Int) = prefs(context).getInt(key(id,"iconIndex"),0)
    fun name(context: Context, id: Int) = prefs(context).getString(key(id,"name"), "") ?: ""
    fun status(context: Context, id: Int) = prefs(context).getString(key(id,"status"), "ready") ?: "ready"
    private fun stored(context: Context, id: Int) = prefs(context).getLong(key(id,"accumulated"), 0L)
    fun elapsed(context: Context, id: Int): Long {
        val saved = stored(context,id)
        if (status(context,id) != "running") return saved
        val startMono = prefs(context).getLong(key(id,"startMono"), SystemClock.elapsedRealtime())
        val startWall = prefs(context).getLong(key(id,"startWall"), System.currentTimeMillis())
        val monoDelta = SystemClock.elapsedRealtime() - startMono
        val delta = if (monoDelta >= 0L) monoDelta else (System.currentTimeMillis() - startWall).coerceAtLeast(0L)
        return saved + delta.coerceAtLeast(0L)
    }
    fun select(context: Context, id: Int, projectId: String, projectName: String, iconIndex: Int) {
        prefs(context).edit().putString(key(id,"project"),projectId).putString(key(id,"name"),projectName).putInt(key(id,"iconIndex"),iconIndex)
            .remove(key(id,"saveFailed")).remove(key(id,"taskId")).remove(key(id,"taskName"))
            .putBoolean(key(id,"detail"),true).remove(key(id,"pickerId")).putString(key(id,"status"),"ready").putLong(key(id,"accumulated"),0L).apply()
    }
    fun selectOrRestore(context: Context, id: Int, projectId: String, projectName: String, iconIndex: Int) {
        val current = project(context,id)
        if (current == projectId) {
            showDetail(context,id)
            return
        }
        // No se permite cambiar el proyecto mientras el cronómetro está corriendo:
        // se evita asignar accidentalmente horas al proyecto equivocado.
        if (current != null && (status(context,id) in setOf("running", "saving", "rejected") || hasPendingSave(context, id))) {
            showDetail(context,id)
            return
        }
        val pref = prefs(context)
        if (current != null && status(context,id) == "paused") {
            pref.edit()
                .putLong(key(id,"saved.$current"),elapsed(context,id))
                .putString(key(id,"savedTask.$current"),taskId(context,id))
                .putString(key(id,"savedTaskName.$current"),taskName(context,id))
                .apply()
        }
        val saved = pref.getLong(key(id,"saved.$projectId"),0L)
        select(context,id,projectId,projectName,iconIndex)
        if (saved > 0L) {
            pref.edit().putLong(key(id,"accumulated"),saved)
                .putString(key(id,"taskId"),pref.getString(key(id,"savedTask.$projectId"),null))
                .putString(key(id,"taskName"),pref.getString(key(id,"savedTaskName.$projectId"),null))
                .putString(key(id,"status"),"paused").apply()
        }
    }

    fun pruneSavedSessions(context: Context, id: Int, visibleProjects: Set<String>) {
        val pref = prefs(context)
        val prefix = key(id, "saved.")
        val edit = pref.edit()
        pref.all.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
            .filterNot { it in visibleProjects }.forEach { projectId ->
                edit.remove(key(id, "saved.$projectId"))
                    .remove(key(id, "savedTask.$projectId"))
                    .remove(key(id, "savedTaskName.$projectId"))
            }
        edit.apply()
    }

    fun start(context: Context, id: Int) {
        if (project(context,id) == null || hasPendingSave(context, id) || status(context,id) in setOf("running", "saving", "rejected")) return
        prefs(context).edit().putLong(key(id,"startMono"),SystemClock.elapsedRealtime())
            .putLong(key(id,"startWall"),System.currentTimeMillis())
            .putString(key(id,"status"),"running").remove(key(id,"saveFailed")).apply()
    }
    fun pause(context: Context, id: Int) {
        if (status(context,id)!="running") return
        val ms=elapsed(context,id)
        prefs(context).edit().putLong(key(id,"accumulated"),ms).putString(key(id,"status"),"paused").apply()
    }
    data class PendingSave(val id: String, val date: String, val project: String, val task: String?, val elapsed: Long)

    fun hasPendingSave(context: Context, id: Int) = prefs(context).contains(key(id, "saveId"))

    fun pendingSave(context: Context, id: Int): PendingSave? {
        val pref = prefs(context)
        val saveId = pref.getString(key(id, "saveId"), null) ?: return null
        val date = pref.getString(key(id, "saveDate"), null) ?: return null
        val project = project(context, id) ?: return null
        return PendingSave(saveId, date, project, taskId(context, id), stored(context, id))
    }

    fun finish(context: Context, id: Int, date: String): PendingSave? {
        val project = project(context, id) ?: return null
        if (needsSaveReview(context, id)) return null
        val previous = pendingSave(context, id)
        val save = previous ?: PendingSave(UUID.randomUUID().toString(), date, project, taskId(context, id), elapsed(context, id))
        // La operación debe sobrevivir a una interrupción antes de escribir en Room.
        val persisted = prefs(context).edit().putString(key(id, "saveId"), save.id)
            .putString(key(id, "saveDate"), save.date).putLong(key(id, "accumulated"), save.elapsed)
            .putString(key(id, "status"), "saving").remove(key(id, "pickerId")).commit()
        if (!persisted) restore(context, id)
        return save.takeIf { persisted }
    }

    fun needsSaveReview(context: Context, id: Int): Boolean =
        when (status(context, id)) {
            "rejected", "unconfirmed" -> true
            "saving" -> !hasPendingSave(context, id)
            else -> false
        }

    fun requireSaveReview(context: Context, id: Int, rejected: Boolean) {
        // Conserva el UUID y los datos hasta que se revise el rechazo.
        prefs(context).edit().putString(key(id, "status"), if (rejected) "rejected" else "unconfirmed").apply()
    }

    fun restore(context: Context, id: Int, discardOperation: Boolean = false) {
        val edit = prefs(context).edit().putString(key(id, "status"), "paused").putBoolean(key(id, "saveFailed"), true)
        if (discardOperation) edit.remove(key(id, "saveId")).remove(key(id, "saveDate"))
        edit.apply()
    }

    fun saveFailed(context: Context, id: Int) = prefs(context).getBoolean(key(id, "saveFailed"), false)
    fun clear(context: Context,id: Int, durable: Boolean = false) {
        val current = project(context,id)
        val edit = prefs(context).edit()
        if (current != null) edit.remove(key(id, "saved.$current"))
            .remove(key(id, "savedTask.$current")).remove(key(id, "savedTaskName.$current"))
        edit.remove(key(id,"project")).remove(key(id,"name"))
            .remove(key(id,"saveFailed")).remove(key(id,"status")).remove(key(id,"taskId")).remove(key(id,"taskName"))
            .remove(key(id,"iconIndex")).remove(key(id,"detail")).remove(key(id,"pickerId")).remove(key(id,"accumulated"))
            .remove(key(id,"saveId")).remove(key(id,"saveDate"))
        if (durable) edit.commit() else edit.apply()
    }
}
