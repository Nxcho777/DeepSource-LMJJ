package cl.duoc.deepsource.ui.viewmodel

import cl.duoc.deepsource.domain.model.CatalogFieldErrors
import cl.duoc.deepsource.domain.model.Project
import cl.duoc.deepsource.domain.model.ProjectTask
import cl.duoc.deepsource.domain.model.RegistrationDates
import cl.duoc.deepsource.domain.model.RegistrationErrors
import cl.duoc.deepsource.domain.model.SyncState
import cl.duoc.deepsource.domain.model.TimeEntry
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.UserRole
import cl.duoc.deepsource.domain.model.parseRegistrationDate
import cl.duoc.deepsource.domain.model.registrationDuration
import cl.duoc.deepsource.domain.model.validateRegistration
import java.time.LocalDate

internal enum class ProjectCategory(val label: String, val emptyMessage: String) {
    ACTIVE("Activos", "No hay proyectos activos."),
    COMPLETED("Completados", "Todavía no tienes proyectos completados."),
    ARCHIVED("Archivados", "No hay proyectos archivados.");

    companion object {
        fun of(project: Project): ProjectCategory = when {
            project.archived -> ARCHIVED
            project.isCompleted -> COMPLETED
            else -> ACTIVE
        }
    }
}

sealed interface CatalogRequest {
    val accessDenied: Boolean get() = false

    data class Loading(val previouslyLoaded: Boolean = false, override val accessDenied: Boolean = false) : CatalogRequest
    data object Ready : CatalogRequest
    data class Failed(val message: String, val offline: Boolean, override val accessDenied: Boolean = false) : CatalogRequest
}

internal enum class CatalogPhase { INITIAL, CONTENT, REFRESHING, EMPTY, ERROR, OFFLINE }

internal val CatalogRequest.refreshesConfirmedResult: Boolean
    get() = this is CatalogRequest.Loading && previouslyLoaded && !accessDenied

internal fun CatalogRequest.phase(hasData: Boolean): CatalogPhase = when (this) {
    is CatalogRequest.Loading -> if (hasData || previouslyLoaded) CatalogPhase.REFRESHING else CatalogPhase.INITIAL
    CatalogRequest.Ready -> if (hasData) CatalogPhase.CONTENT else CatalogPhase.EMPTY
    is CatalogRequest.Failed -> if (offline && hasData) CatalogPhase.OFFLINE else CatalogPhase.ERROR
}

data class WorkspaceUiState(
    val projects: List<Project> = emptyList(),
    val currentUserId: String = "",
    val users: List<User> = emptyList(),
    val timeEntries: List<TimeEntry> = emptyList(),
    val teamHistory: Map<String, List<TimeEntry>> = emptyMap(),
    val participantNames: Map<String, Map<String, String>> = emptyMap(),
    val tasks: List<ProjectTask> = emptyList(),
    val selectedProjectId: String = "project-1",
    val isLoading: Boolean = true,
    val error: String? = null,
    val catalogRequest: CatalogRequest = CatalogRequest.Ready
) {
    internal val visibleProjects: List<Project> get() = if (catalogRequest.accessDenied) emptyList() else projects
    internal val projectsByCategory: Map<ProjectCategory, List<Project>>
        get() = visibleProjects.groupBy(ProjectCategory::of)
    val selectedProject: Project? get() = visibleProjects.firstOrNull { it.id == selectedProjectId && !it.archived }
        ?: visibleProjects.firstOrNull { !it.archived }
    internal fun catalogPhase(hasData: Boolean): CatalogPhase = when {
        error != null -> CatalogPhase.ERROR
        isLoading && !hasData -> CatalogPhase.INITIAL
        else -> catalogRequest.phase(hasData)
    }
    val currentUser: User? get() = users.firstOrNull { it.id == currentUserId }
    val isAdmin: Boolean get() = currentUser?.role == UserRole.ADMIN
    val canManageTasks: Boolean get() = currentUser?.role?.canManageTasks == true
    val canRegisterTime: Boolean get() = currentUser?.role?.canRegisterTime == true
    val pendingCount: Int get() = timeEntries.count { it.syncState == SyncState.PENDING }
    val rejectedCount: Int get() = timeEntries.count { it.syncState == SyncState.REJECTED }

    fun historyFor(projectId: String): List<TimeEntry> =
        timeEntries.filter { it.projectId == projectId } + teamHistory[projectId].orEmpty()

    val profileProjects: List<Project> get() = visibleProjects.filter { it.isCompleted && !it.archived }.take(3)
}

data class RegisterTimeUiState(
    val userId: String = "",
    val date: String = RegistrationDates().defaultDate.toString(),
    val hours: String = "00",
    val minutes: String = "00",
    val task: String = "",
    val selectedTaskId: String? = null,
    val description: String = "",
    val isSaving: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false,
    val receipt: TimeReceipt? = null,
    val durationTouched: Boolean = false,
    val taskTouched: Boolean = false
) {
    val parsedDate: LocalDate? get() = parseRegistrationDate(date)
    val durationMinutes: Int get() = registrationDuration(hours, minutes)
    val errors: RegistrationErrors
        get() = validateRegistration(parsedDate, hours, minutes, selectedTaskId, description)
    val isValid: Boolean get() = errors.valid
    val durationError: String? get() = errors.duration.takeIf { durationTouched }
    val taskError: String? get() = errors.task.takeIf { taskTouched }
}

data class TimeReceipt(
    val entryId: String,
    val projectName: String,
    val taskName: String,
    val date: String,
    val durationMinutes: Int
) {
    val durationLabel: String
        get() = "${durationMinutes / 60} h ${(durationMinutes % 60).toString().padStart(2, '0')} min"
}

data class CreateProjectUiState(
    val isSaving: Boolean = false,
    val error: String? = null,
    val createdProjectId: String? = null,
    val fields: CatalogFieldErrors? = null
)

internal data class ProjectTasksUiState(
    val projectId: String,
    val request: CatalogRequest = CatalogRequest.Loading()
)
