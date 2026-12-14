package cl.duoc.deepsource.data.repository

import androidx.room.withTransaction
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.local.toEntity
import cl.duoc.deepsource.data.remote.ProfileUpdate
import cl.duoc.deepsource.data.remote.TimeUpload
import cl.duoc.deepsource.data.remote.WorklogDto
import cl.duoc.deepsource.data.remote.WorkspaceApi
import cl.duoc.deepsource.domain.model.TimeEntry
import cl.duoc.deepsource.domain.model.User
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import retrofit2.HttpException

class WorklogSync(
    private val database: DeepSourceDatabase,
    private val api: WorkspaceApi,
    private val uid: String
) {
    private val dao = database.dao()
    private val history = MutableStateFlow<Map<String, List<TimeEntry>>>(emptyMap())
    val teamHistory = history.asStateFlow()
    private val names = MutableStateFlow<Map<String, Map<String, String>>>(emptyMap())
    val participantNames = names.asStateFlow()

    fun dropHistory() {
        history.value = emptyMap()
        names.value = emptyMap()
    }

    internal suspend fun prune(visible: Set<String>) {
        history.value = history.value.filterKeys { it in visible }
        names.value = names.value.filterKeys { it in visible }
        database.withTransaction {
            dao.hideCatalog()
            visible.toList().chunked(500).forEach { dao.revealProjects(it) }
            dao.purgeHiddenEntries()
            dao.purgeHiddenTasks()
            dao.purgeHiddenProjects()
        }
    }

    internal suspend fun uploadPending() {
        for (entry in dao.pendingEntries(uid)) {
            val task = checkNotNull(entry.taskId) { "El registro pendiente requiere una tarea." }
            try {
                api.upload(entry.projectId, entry.id, TimeUpload(task, entry.durationMinutes, entry.date, entry.note))
            } catch (error: HttpException) {
                if (error.code() !in definitiveRejections) throw error
                database.withTransaction {
                    if (dao.rejectEntry(entry.id) != 0) dao.addMinutes(entry.projectId, -entry.durationMinutes)
                }
            }
        }
    }

    internal suspend fun project(id: String): WorklogDto = api.worklog(id)

    internal suspend fun reconcile(worklog: WorklogDto) {
        val project = worklog.project
        val total = checkNotNull(project.registeredMinutes)
        database.withTransaction {
            dao.upsertProject(project.toEntity(total))
            dao.clearConfirmed(project.id)
            dao.upsertEntries(worklog.entries.filter { it.userId == uid }.map { it.toEntity() })
            val provisional = dao.pendingMinutes(project.id, uid)
            val sum = (total + provisional).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            dao.upsertProject(project.toEntity(sum))
        }
    }

    internal fun publish(worklogs: List<WorklogDto>) {
        names.value = worklogs.associate { it.project.id to it.participants }
        history.value = worklogs.associate { log ->
            log.project.id to log.entries.filterNot { it.userId == uid }.map { it.toDomain() }
        }
    }

    suspend fun refreshProfile(): User = saveProfile(api.profile().toDomain())
    suspend fun rename(name: String): User = saveProfile(api.rename(ProfileUpdate(name)).toDomain())

    private suspend fun saveProfile(user: User): User {
        check(user.id == uid) { "El perfil no corresponde a la sesión." }
        dao.upsertUser(user.toEntity())
        return user
    }

    private companion object {
        val definitiveRejections = setOf(400, 403, 404, 409)
    }
}
