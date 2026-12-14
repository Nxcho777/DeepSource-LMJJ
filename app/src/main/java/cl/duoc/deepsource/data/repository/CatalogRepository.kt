package cl.duoc.deepsource.data.repository

import androidx.room.withTransaction
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.local.toDomain
import cl.duoc.deepsource.data.remote.*
import cl.duoc.deepsource.domain.model.Project
import cl.duoc.deepsource.domain.model.ProjectTask
import cl.duoc.deepsource.domain.model.InitialTaskDraft
import cl.duoc.deepsource.domain.model.MAX_INITIAL_TASKS
import cl.duoc.deepsource.domain.model.validateCatalogFields
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import java.util.UUID

class CatalogRepository(
    private val database: DeepSourceDatabase,
    private val projects: ProjectsApi,
    private val tasks: TasksApi,
    private val worklog: WorklogSync? = null
) {
    private val dao = database.dao()
    private val mutex = database.syncMutex

    suspend fun refresh() = mutex.withLock {
        val remoteProjects = projects.list()
        val visibleIds = remoteProjects.mapTo(mutableSetOf()) { it.id }
        if (worklog == null) {
            val remoteTasks = tasks.listAll()
            database.withTransaction {
                dao.hideCatalog()
                remoteProjects.forEach { cache(it) }
                remoteTasks.forEach { if (it.projectId in visibleIds) dao.upsertTask(it.toEntity()) }
            }
        } else {
            worklog.prune(visibleIds)
            // Confirmed entries in a new cache reference the account's Room profile.
            worklog.refreshProfile()
            worklog.uploadPending()
            val snapshots = mutableListOf<WorklogDto>()
            for (item in remoteProjects) {
                try {
                    snapshots += worklog.project(item.id)
                } catch (error: HttpException) {
                    if (error.code() != 404) throw error
                    visibleIds.remove(item.id)
                    worklog.prune(visibleIds)
                }
            }
            val remoteTasks = tasks.listAll()
            database.withTransaction {
                snapshots.forEach { worklog.reconcile(it) }
                remoteTasks.forEach { if (it.projectId in visibleIds) dao.upsertTask(it.toEntity()) }
            }
            worklog.publish(snapshots)
        }
        visibleIds.toSet()
    }

    suspend fun saveProject(
        actor: String, existing: Project?, name: String, client: String, description: String, hours: Int, iconIndex: Int,
        newId: String = UUID.randomUUID().toString(), initialTasks: List<InitialTaskDraft> = emptyList()
    ): Project = mutex.withLock {
        requireAdmin(actor)
        require(validateCatalogFields(name, client, description, hours).valid) {
            "Revisa los campos del proyecto."
        }
        require(hours in 1..100000 && iconIndex in 0..15) { "Revisa las horas y el ícono del proyecto." }
        val dto = ProjectDto(existing?.id ?: newId,
            name.trim(), description.trim(), client.trim(), hours * 60, iconIndex, existing?.isCompleted ?: false)
        require(initialTasks.isEmpty() || existing == null) { "Las tareas iniciales se guardan al crear el proyecto." }
        require(initialTasks.size <= MAX_INITIAL_TASKS &&
            initialTasks.map(InitialTaskDraft::id).toSet().size == initialTasks.size &&
            initialTasks.all { validateCatalogFields(it.name, null, it.description, it.estimatedHours).valid }
        ) { "Revisa las tareas iniciales." }
        val saved = if (existing == null) {
            val tasks = initialTasks.map {
                InitialTaskDto(it.id, it.name.trim(), it.description.trim(), it.estimatedHours * 60)
            }
            projects.createWithTasks(CreateProjectWithTasks(dto, tasks))
        } else projects.update(dto.id, dto)
        val confirmedTasks = if (existing == null) {
            // Projects has already committed. A failed Tasks read can be retried during catalog refresh.
            try {
                tasks.list(saved.id)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }
        } else emptyList()
        database.withTransaction {
            val project = cache(saved).toDomain()
            confirmedTasks.filter { it.projectId == project.id }.forEach { dao.upsertTask(it.toEntity()) }
            project
        }
    }

    suspend fun finishProject(actor: String, id: String) = mutex.withLock {
        requireTaskEditor(actor)
        val localProject = requireNotNull(dao.getProject(id)) { "Proyecto no encontrado." }
        require(!localProject.archived && !localProject.isCompleted &&
            localProject.registeredMinutes >= localProject.totalMinutes) { "El proyecto no alcanza el 100 % o ya está terminado." }
        val remote = projects.get(id)
        require((remote.registeredMinutes ?: localProject.registeredMinutes) >= remote.totalMinutes) { "El proyecto no alcanza el 100 %." }
        val saved = projects.update(id, remote.copy(isCompleted = true))
        database.withTransaction { cache(saved) }
    }

    suspend fun deleteProject(actor: String, id: String) = mutex.withLock {
        requireAdmin(actor)
        projects.delete(id)
        dao.archiveProject(id)
    }

    suspend fun saveTask(
        actor: String, projectId: String, existing: ProjectTask?, name: String, description: String, hours: Int,
        newId: String = UUID.randomUUID().toString()
    ): ProjectTask = mutex.withLock {
        requireTaskEditor(actor)
        require(validateCatalogFields(name, null, description, hours).valid) {
            "Revisa los campos de la tarea."
        }
        require(existing == null || existing.projectId == projectId) { "La tarea pertenece a otro proyecto." }
        require(dao.getProject(projectId)?.archived == false) { "Proyecto no disponible." }
        val dto = TaskDto(existing?.id ?: newId, projectId, name.trim(), description.trim(), hours * 60)
        val saved = if (existing == null) {
            onConflict({ tasks.create(projectId, dto) }, {
                tasks.get(projectId, dto.id).also { check(it == dto) { "La tarea ya se guardó con otros datos. Actualiza el catálogo." } }
            })
        } else tasks.update(projectId, dto.id, dto)
        saved.toEntity().also { dao.upsertTask(it) }.toDomain()
    }

    suspend fun deleteTask(actor: String, task: ProjectTask) = mutex.withLock {
        requireTaskEditor(actor)
        tasks.delete(task.projectId, task.id)
        dao.archiveTask(task.id)
    }

    suspend fun refreshProjectTasks(projectId: String) = mutex.withLock {
        val remote = tasks.list(projectId)
        database.withTransaction {
            if (dao.getProject(projectId) == null) return@withTransaction
            val projectTasks = remote.filter { it.projectId == projectId }
            val remoteIds = projectTasks.mapTo(mutableSetOf()) { it.id }
            dao.getTasks(projectId).filter { it.id !in remoteIds }.forEach { dao.archiveTask(it.id) }
            projectTasks.forEach { dao.upsertTask(it.toEntity()) }
        }
        remote.filter { it.projectId == projectId && !it.archived }.mapTo(mutableSetOf()) { it.id }
    }

    private suspend fun cache(dto: ProjectDto) =
        dto.toEntity(dao.getCachedProject(dto.id)?.registeredMinutes ?: dto.registeredMinutes ?: 0).also { dao.upsertProject(it) }

    private suspend fun requireAdmin(actor: String) {
        check(dao.getUser(actor)?.role == "ADMIN") { "No tienes permisos de administrador." }
    }

    private suspend fun requireTaskEditor(actor: String) {
        check(dao.getUser(actor)?.role in setOf("ADMIN", "PROJECT_MANAGER")) { "No puedes modificar las tareas." }
    }

    private suspend fun <T> onConflict(create: suspend () -> T, read: suspend () -> T): T = try {
        create()
    } catch (error: HttpException) {
        if (error.code() == 409) read() else throw error
    }
}
