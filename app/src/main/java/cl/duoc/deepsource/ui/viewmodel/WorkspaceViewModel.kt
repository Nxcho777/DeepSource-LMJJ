package cl.duoc.deepsource.ui.viewmodel

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cl.duoc.deepsource.data.repository.DeepSourceRepository
import cl.duoc.deepsource.data.auth.AuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.repository.CatalogRepository
import cl.duoc.deepsource.data.repository.WorklogSync
import cl.duoc.deepsource.data.repository.WorklogWorker
import cl.duoc.deepsource.domain.model.SyncState
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.remote.HolidayRepository
import cl.duoc.deepsource.data.remote.NetworkClients
import cl.duoc.deepsource.domain.model.ProjectTask
import cl.duoc.deepsource.domain.model.Project
import cl.duoc.deepsource.domain.model.InitialTaskDraft
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.notification.AndroidTimeEntryNotifier
import cl.duoc.deepsource.notification.TimeEntryNotifier
import cl.duoc.deepsource.widget.DeepSourceWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import cl.duoc.deepsource.domain.model.profileNameError
import cl.duoc.deepsource.domain.model.validateCatalogFields
import java.util.UUID
import retrofit2.HttpException
class WorkspaceViewModel(
    private val repository: DeepSourceRepository,
    private val savedStateHandle: SavedStateHandle,
    private val refreshWidget: suspend () -> Unit,
    private val notifier: TimeEntryNotifier,
    private val context: Context,
    private val catalog: CatalogRepository? = null,
    private val holidays: HolidayRepository? = null,
    private val account: User? = null,
    private val auth: AuthRepository? = null,
    private val worklog: WorklogSync? = null
) : ViewModel() {
    companion object {
        fun factory(context: Context, account: User, auth: AuthRepository) = viewModelFactory {
            initializer {
                val database = DeepSourceDatabase.forAccount(context, account.id)
                val worklog = WorklogSync(database, NetworkClients.workspace(auth, account.id), account.id)
                val catalog = CatalogRepository(database, NetworkClients.projects(auth, account.id),
                    NetworkClients.tasks(auth, account.id), worklog)
                val local = DeepSourceRepository(database, account)
                WorkspaceViewModel(
                    local, SavedStateHandle(),
                    { DeepSourceWidgetProvider.reconcileCatalog(context, account, local) },
                    AndroidTimeEntryNotifier(context, ownerId = account.id), context.applicationContext, catalog,
                    HolidayRepository(NetworkClients.holidays), account, auth, worklog
                )
            }
        }
    }

    private val _uiState = MutableStateFlow(WorkspaceUiState(
        selectedProjectId = savedStateHandle["projectId"] ?: "project-1",
        currentUserId = account?.id ?: savedStateHandle["currentUserId"] ?: "",
        catalogRequest = if (catalog == null) CatalogRequest.Ready else CatalogRequest.Loading()
    ))
    val uiState: StateFlow<WorkspaceUiState> = _uiState.asStateFlow()

    private val draft = RegistrationDraft(savedStateHandle, account?.id)
    private val _registerState = draft.state
    val registerState = _registerState.asStateFlow()

    private val _createProjectState = MutableStateFlow(CreateProjectUiState())
    val createProjectState: StateFlow<CreateProjectUiState> = _createProjectState.asStateFlow()

    private val _catalogError = MutableStateFlow<String?>(null)
    val catalogError = combine(uiState, _catalogError) { state, mutationError ->
        (state.catalogRequest as? CatalogRequest.Failed)?.message ?: mutationError
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val _holidayDates = MutableStateFlow<Map<LocalDate, String>>(emptyMap())
    val holidayDates = _holidayDates.asStateFlow()
    private val _taskState = MutableStateFlow(CreateProjectUiState())
    val taskState = _taskState.asStateFlow()
    private val _projectTasksState = MutableStateFlow<ProjectTasksUiState?>(null)
    internal val projectTasksState = _projectTasksState.asStateFlow()
    private var loadingProjectTasks: kotlinx.coroutines.Job? = null
    private var newProjectId = UUID.randomUUID().toString()
    private var newTaskId = UUID.randomUUID().toString()

    private var refreshingCatalog: kotlinx.coroutines.Job? = null
    private var accountPrepared = account == null

    fun refreshCatalog() {
        val remote = catalog ?: return
        if (!accountPrepared || !sessionMatches() || refreshingCatalog?.isActive == true) return
        val previous = _uiState.value.catalogRequest
        _catalogError.value = null
        _uiState.update { it.copy(catalogRequest = CatalogRequest.Loading(previous is CatalogRequest.Ready, previous.accessDenied)) }
        refreshingCatalog = viewModelScope.launch {
            try {
                val visible = remote.refresh()
                // Room can still be delivering its invalidation after the transaction has committed.
                if (visible.isNotEmpty()) uiState.first { state ->
                    state.error != null || state.projects.any { it.id in visible }
                }
                if (!sessionMatches()) return@launch
                _uiState.update { state ->
                    state.copy(catalogRequest = CatalogRequest.Ready,
                        teamHistory = worklog?.teamHistory?.value ?: state.teamHistory,
                        participantNames = worklog?.participantNames?.value ?: state.participantNames)
                }
                refreshNativeWidget()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (!sessionMatches()) return@launch
                val failure = catalogFailure(error, previous.accessDenied)
                if (failure.accessDenied) worklog?.dropHistory()
                _uiState.update { it.copy(catalogRequest = failure) }
                refreshNativeWidget()
            }
        }
    }

    private suspend fun refreshNativeWidget() {
        try {
            refreshWidget()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Widget errors do not change the result of the workspace operation.
        }
    }

    fun loadHolidays(years: IntRange) {
        val repository = holidays ?: return
        viewModelScope.launch {
            for (year in years) {
                try {
                    val dates = repository.forYear(year)
                    _holidayDates.update { it + dates }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // The date picker remains available without the advisory.
                }
            }
        }
    }

    fun resetCreateProjectState() {
        if (!_createProjectState.value.isSaving) {
            _createProjectState.value = CreateProjectUiState()
            newProjectId = UUID.randomUUID().toString()
        }
    }

    fun createProject(name: String, client: String, description: String, totalHours: Int, iconIndex: Int,
        existing: Project? = null) = createProject(name, client, description, totalHours.toString(), iconIndex, existing)

    fun createProject(name: String, client: String, description: String, hours: String, iconIndex: Int,
        existing: Project? = null, initialTasks: List<InitialTaskDraft> = emptyList()) {
        if (_createProjectState.value.isSaving) return
        val totalHours = hours.toIntOrNull()
        val fields = validateCatalogFields(name, client, description, totalHours, iconIndex)
        if (!fields.valid || totalHours == null) {
            _createProjectState.value = CreateProjectUiState(fields = fields)
            return
        }
        _createProjectState.value = CreateProjectUiState(isSaving = true)
        viewModelScope.launch {
            try {
                val project = requireCatalog().saveProject(_uiState.value.currentUserId, existing,
                    name, client, description, totalHours, iconIndex, newProjectId, initialTasks)
                _catalogError.value = null
                refreshNativeWidget()
                _createProjectState.value = CreateProjectUiState(createdProjectId = project.id)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _createProjectState.value = CreateProjectUiState(error = catalogErrorMessage(error))
            }
        }
    }

    fun finishProject(projectId: String) {
        viewModelScope.launch {
            try {
                val remote = requireCatalog()
                if (worklog != null) remote.refresh()
                remote.finishProject(_uiState.value.currentUserId, projectId)
                refreshNativeWidget()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _catalogError.value = catalogErrorMessage(error)
            }
        }
    }

    init {
        worklog?.teamHistory?.let { updates ->
            viewModelScope.launch { updates.collect { history -> _uiState.update { it.copy(teamHistory = history) } } }
        }
        worklog?.participantNames?.let { updates ->
            viewModelScope.launch { updates.collect { names -> _uiState.update { it.copy(participantNames = names) } } }
        }
        viewModelScope.launch {
            try {
                if (!sessionMatches()) return@launch
                if (account != null) repository.prepareWorkspace(account)
                accountPrepared = true
                refreshCatalog()
                combine(
                    combine(repository.observeProjects(), repository.observeUsers(), repository.observeTimeEntries()) { projects, users, entries ->
                        Triple(projects, users, entries)
                    },
                    repository.observeTasks()
                ) { original, tasks -> original to tasks }.collect { (original, tasks) ->
                    if (!sessionMatches()) return@collect
                    val (projects, users, entries) = original
                    _uiState.update { it.copy(projects = projects, users = users, timeEntries = entries, tasks = tasks, isLoading = false, error = null) }
                    val selected = _registerState.value.selectedTaskId
                    if (selected != null && tasks.none {
                        it.id == selected && it.projectId == _uiState.value.selectedProject?.id && !it.archived
                    }) {
                        draft.clearTask()
                        markTaskTouched()
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _uiState.update { it.copy(isLoading = false, error = "No se pudieron cargar los datos locales. Vuelve a abrir la aplicación.") }
            }
        }
    }

    fun logout() {
        // Eliminar la identidad activa y los datos temporales del formulario.
        savedStateHandle.remove<String>("currentUserId")
        draft.clear()
        refreshingCatalog?.cancel()
        loadingProjectTasks?.cancel()
        _uiState.value = WorkspaceUiState()
    }

    fun updateAccount(user: User) {
        if (user.id == account?.id && worklog == null) viewModelScope.launch { repository.setAccount(user) }
    }

    private fun sessionMatches(): Boolean = auth == null ||
        (auth.session.value as? Session.Verified)?.user?.let { it.id == account?.id && it.role == account?.role } == true

    fun saveProfileName(name: String, onComplete: (String?) -> Unit) {
        val userId = _uiState.value.currentUserId
        profileNameError(name)?.let { return onComplete(it) }
        if (!sessionMatches()) return onComplete("Inicia sesión nuevamente.")
        viewModelScope.launch {
            val errorMessage = try {
                val cleanName = name.trim()
                when {
                    worklog != null -> worklog.rename(cleanName)
                    auth == null -> repository.renameUser(userId, cleanName)
                    else -> repository.setAccount(auth.rename(cleanName))
                }
                null
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                profileErrorMessage(error)
            }
            onComplete(errorMessage)
        }
    }

    fun selectProject(id: String) {
        draft.clearTask()
        savedStateHandle["projectId"] = id
        _uiState.update { it.copy(selectedProjectId = id) }
    }

    fun selectUser(id: String) {
        if (account != null && account.id != id) return
        savedStateHandle["userId"] = id
        _registerState.update { it.copy(userId = id) }
    }

    fun setDate(value: String) = changeForm("date", value) { it.copy(date = value) }
    fun setHours(value: String) = changeForm("hours", value) { it.copy(hours = value) }
    fun setMinutes(value: String) = changeForm("minutes", value) { it.copy(minutes = value) }
    fun setTask(value: String) = changeForm("task", value) { it.copy(task = value) }
    fun setDescription(value: String) = changeForm("description", value) { it.copy(description = value) }
    fun selectTask(task: ProjectTask) = draft.selectTask(task)

    fun resetTaskState() {
        if (!_taskState.value.isSaving) {
            _taskState.value = CreateProjectUiState()
            newTaskId = UUID.randomUUID().toString()
        }
    }

    fun createTask(name: String, description: String, estimatedHours: Int, existing: ProjectTask? = null) =
        createTask(name, description, estimatedHours.toString(), existing)

    fun createTask(name: String, description: String, hours: String, existing: ProjectTask? = null) {
        val projectId = existing?.projectId ?: _uiState.value.selectedProject?.id ?: return
        saveTask(projectId, name, description, hours, existing, selectInRegister = true)
    }

    internal fun saveProjectTask(projectId: String, name: String, description: String, hours: String, existing: ProjectTask?) {
        val project = _uiState.value.projects.firstOrNull { it.id == projectId } ?: return
        if (!canManageProjectTasks(project) || project.isCompleted) return
        saveTask(projectId, name, description, hours, existing, selectInRegister = false)
    }

    private fun saveTask(
        projectId: String,
        name: String,
        description: String,
        hours: String,
        existing: ProjectTask?,
        selectInRegister: Boolean
    ) {
        if (_taskState.value.isSaving) return
        val estimatedHours = hours.toIntOrNull()
        val fields = validateCatalogFields(name, null, description, estimatedHours)
        if (!fields.valid || estimatedHours == null) {
            _taskState.value = CreateProjectUiState(fields = fields)
            return
        }
        runTaskChange {
            val task = saveTask(_uiState.value.currentUserId, projectId, existing, name, description, estimatedHours, newTaskId)
            if (selectInRegister && _uiState.value.selectedProject?.id == task.projectId) selectTask(task)
            task.id
        }
    }

    internal fun refreshProjectTasks(projectId: String) {
        if (!sessionMatches() || _uiState.value.catalogRequest.accessDenied) return
        if (loadingProjectTasks?.isActive == true && _projectTasksState.value?.projectId == projectId) return
        loadingProjectTasks?.cancel()
        val previous = _projectTasksState.value?.takeIf { it.projectId == projectId }?.request
        val deniedPreviously = previous?.accessDenied == true
        _projectTasksState.value = ProjectTasksUiState(projectId, CatalogRequest.Loading(previous is CatalogRequest.Ready, deniedPreviously))
        loadingProjectTasks = viewModelScope.launch {
            try {
                val activeIds = requireCatalog().refreshProjectTasks(projectId)
                if (activeIds.isNotEmpty()) uiState.first { state ->
                    state.error != null || state.projects.none { it.id == projectId } ||
                        state.tasks.any { it.id in activeIds && !it.archived }
                }
                if (sessionMatches()) _projectTasksState.value = ProjectTasksUiState(projectId, CatalogRequest.Ready)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (!sessionMatches()) return@launch
                val failure = catalogFailure(error, deniedPreviously || (error as? HttpException)?.code() == 404)
                _projectTasksState.value = ProjectTasksUiState(projectId, failure)
                if (failure.accessDenied) refreshCatalog()
            }
        }
    }

    private fun canManageProjectTasks(project: Project): Boolean =
        sessionMatches() && _uiState.value.canManageTasks && !project.archived

    fun deleteProject(project: Project) = mutateCatalog {
        deleteProject(_uiState.value.currentUserId, project.id)
        if (_uiState.value.selectedProjectId == project.id) selectProject("")
    }

    fun deleteTask(task: ProjectTask) = mutateCatalog {
        removeTask(this, task)
    }

    internal fun deleteProjectTask(task: ProjectTask) {
        val project = _uiState.value.projects.firstOrNull { it.id == task.projectId } ?: return
        if (!canManageProjectTasks(project)) return
        runTaskChange {
            removeTask(this, task)
            task.id
        }
    }

    private suspend fun removeTask(catalog: CatalogRepository, task: ProjectTask) {
        catalog.deleteTask(_uiState.value.currentUserId, task)
        if (_registerState.value.selectedTaskId == task.id) selectProject(task.projectId)
    }

    private fun runTaskChange(operation: suspend CatalogRepository.() -> String) {
        if (_taskState.value.isSaving) return
        _taskState.value = CreateProjectUiState(isSaving = true)
        viewModelScope.launch {
            try {
                val taskId = requireCatalog().operation()
                _taskState.value = CreateProjectUiState(createdProjectId = taskId)
                refreshNativeWidget()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _taskState.value = CreateProjectUiState(error = catalogErrorMessage(error))
            }
        }
    }

    private fun mutateCatalog(operation: suspend CatalogRepository.() -> Unit) {
        viewModelScope.launch {
            try {
                requireCatalog().operation()
                _catalogError.value = null
                refreshNativeWidget()
                refreshCatalog()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _catalogError.value = catalogErrorMessage(error)
            }
        }
    }

    private fun requireCatalog(): CatalogRepository =
        checkNotNull(catalog) { "Configura las URL de los servicios para modificar el catálogo." }

    fun markDurationTouched() {
        _registerState.update { it.copy(durationTouched = true) }
    }

    fun markTaskTouched() {
        _registerState.update { it.copy(taskTouched = true) }
    }

    private fun changeForm(key: String, value: String, update: (RegisterTimeUiState) -> RegisterTimeUiState) =
        draft.change(key, value, update)

    fun saveTimeEntry() {
        val form = _registerState.value
        val workspace = _uiState.value
        if (form.isSaving || form.receipt != null || workspace.isLoading) return
        if (!form.isValid) {
            _registerState.update { it.copy(durationTouched = true, taskTouched = true, isError = true) }
            return
        }
        val project = workspace.selectedProject ?: return
        if (workspace.tasks.none { it.id == form.selectedTaskId && it.projectId == project.id && !it.archived }) {
            draft.clearTask()
            markTaskTouched()
            return
        }
        if (!sessionMatches() || !workspace.canRegisterTime) return
        val user = workspace.users.firstOrNull { it.id == form.userId } ?: return
        _registerState.update { it.copy(isSaving = true, message = null, isError = false) }
        viewModelScope.launch {
            try {
                val entry = repository.addTimeEntry(project.id, user.id, form.durationMinutes, form.date, form.description.trim(), form.selectedTaskId)
                refreshNativeWidget()
                if (sessionMatches()) runCatching { notifier.notifySaved(entry, project.name) }
                if (entry.syncState == SyncState.PENDING) {
                    runCatching { WorklogWorker.schedule(context, user.id) }
                    refreshCatalog()
                }
                draft.recordReceipt(TimeReceipt(entry.id, project.name, entry.note, entry.date, entry.durationMinutes))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _registerState.update { it.copy(isSaving = false, message = registrationErrorMessage(error), isError = true) }
            }
        }
    }

    fun acceptReceipt() {
        _registerState.update { it.copy(receipt = null) }
    }
}
