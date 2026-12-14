package cl.duoc.deepsource.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cl.duoc.deepsource.data.auth.AuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.remote.AdminAccount
import cl.duoc.deepsource.data.remote.AdminApi
import cl.duoc.deepsource.data.remote.AdminProject
import cl.duoc.deepsource.data.remote.AssignmentUpdate
import cl.duoc.deepsource.data.remote.Backend
import cl.duoc.deepsource.data.remote.NetworkClients
import cl.duoc.deepsource.data.remote.RoleUpdate
import cl.duoc.deepsource.domain.model.UserRole
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import kotlin.coroutines.coroutineContext

internal sealed interface AdminChange {
    data class Role(val role: UserRole) : AdminChange
    data class Assignment(val project: AdminProject, val assigned: Boolean) : AdminChange
}

internal data class AdminState(
    val open: Boolean = false,
    val busy: Boolean = false,
    val accounts: List<AdminAccount> = emptyList(),
    val query: String = "",
    val next: String? = null,
    val selected: AdminAccount? = null,
    val projects: List<AdminProject> = emptyList(),
    val assigned: Set<String> = emptySet(),
    val detailsLoaded: Boolean = false,
    val pending: AdminChange? = null,
    val error: String? = null,
    val message: String? = null
)

internal class AdminManagementViewModel(
    private val owner: String,
    private val session: StateFlow<Session>,
    private val api: AdminApi
) : ViewModel() {
    companion object {
        fun factory(auth: AuthRepository, uid: String) = viewModelFactory {
            initializer {
                val api = NetworkClients.backend(Backend.PROJECTS, auth, uid).create(AdminApi::class.java)
                AdminManagementViewModel(uid, auth.session, api)
            }
        }
    }

    private val state = MutableStateFlow(AdminState())
    val uiState = state.asStateFlow()
    private var operation: Job? = null
    private var generation = 0L

    init {
        viewModelScope.launch {
            session.collect { if (!canAccess()) close() }
        }
    }

    fun canAccess(): Boolean =
        (session.value as? Session.Verified)?.user?.let { it.id == owner && it.role == UserRole.ADMIN } == true

    fun isOwnAccount(uid: String): Boolean = owner == uid

    fun open() {
        if (!canAccess() || state.value.open) return
        state.value = AdminState(open = true)
        search("")
    }

    fun close() {
        generation++
        operation?.cancel()
        state.value = AdminState()
    }

    fun search(query: String) {
        if (!available() || query.length > 254) return
        val normalized = query.trim()
        state.value = AdminState(open = true, query = normalized)
        loadPage(normalized, null)
    }

    fun nextPage() {
        if (!available() || state.value.selected != null) return
        val current = state.value
        current.next?.let { loadPage(current.query, it) }
    }

    private fun loadPage(query: String, cursor: String?) = execute {
        val page = api.accounts(query, cursor)
        ensureCurrent()
        state.update {
            it.copy(accounts = (it.accounts + page.users).distinctBy(AdminAccount::uid),
                next = page.nextCursor?.takeIf { next -> next.isNotBlank() && next != cursor })
        }
    }

    fun select(uid: String) {
        if (!available()) return
        val account = state.value.accounts.firstOrNull { it.uid == uid } ?: return
        state.update {
            it.copy(selected = account, projects = emptyList(), assigned = emptySet(),
                detailsLoaded = false, pending = null, error = null, message = null)
        }
        refreshDetails()
    }

    fun refreshDetails() {
        if (!available()) return
        val selected = state.value.selected ?: return
        state.update { it.copy(detailsLoaded = false, pending = null) }
        execute {
            val projects = api.projects()
            ensureCurrent()
            val details = api.assignments(selected.uid)
            ensureCurrent()
            check(details.account.uid == selected.uid)
            state.update {
                it.copy(selected = details.account, projects = projects, assigned = details.projectIds.toSet(),
                    accounts = it.accounts.map { account -> if (account.uid == selected.uid) details.account else account },
                    detailsLoaded = true)
            }
        }
    }

    fun backToAccounts() {
        if (!available()) return
        state.update {
            it.copy(selected = null, projects = emptyList(), assigned = emptySet(), detailsLoaded = false,
                pending = null, error = null, message = null)
        }
    }

    fun proposeRole(role: UserRole) {
        if (!available() || !state.value.detailsLoaded) return
        val account = state.value.selected ?: return
        if (account.uid != owner && account.role != role) state.update { it.copy(pending = AdminChange.Role(role)) }
    }

    fun proposeAssignment(projectId: String) {
        if (!available() || !state.value.detailsLoaded) return
        val current = state.value
        val project = current.projects.firstOrNull { it.id == projectId } ?: return
        val assigned = projectId !in current.assigned
        if (assigned && (project.archived || current.selected?.disabled != false)) return
        state.update { it.copy(pending = AdminChange.Assignment(project, assigned)) }
    }

    fun cancelConfirmation() = state.update { it.copy(pending = null) }

    fun confirm() {
        if (!available()) return
        val current = state.value
        val selected = current.selected ?: return
        val change = current.pending ?: return
        state.update { it.copy(pending = null) }
        execute(mutation = true) {
            when (change) {
                is AdminChange.Role -> {
                    api.setRole(selected.uid, RoleUpdate(change.role))
                    ensureCurrent()
                    val updated = selected.copy(role = change.role)
                    state.update { it.copy(selected = updated,
                        accounts = it.accounts.map { account -> if (account.uid == updated.uid) updated else account },
                        message = "Rol actualizado.") }
                }
                is AdminChange.Assignment -> {
                    api.setAssignment(change.project.id, selected.uid, AssignmentUpdate(change.assigned))
                    ensureCurrent()
                    state.update { it.copy(
                        assigned = if (change.assigned) it.assigned + change.project.id else it.assigned - change.project.id,
                        message = if (change.assigned) "Usuario asignado." else "Asignación retirada.") }
                }
            }
        }
    }

    private fun available() = canAccess() && state.value.open && !state.value.busy

    private suspend fun ensureCurrent() {
        coroutineContext.ensureActive()
        if (!canAccess()) throw CancellationException("La sesión administrativa cambió.")
    }

    private fun execute(mutation: Boolean = false, action: suspend () -> Unit) {
        if (!available()) return
        val currentGeneration = ++generation
        state.update { it.copy(busy = true, error = null, message = null) }
        operation = viewModelScope.launch {
            try {
                if (canAccess()) action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (generation != currentGeneration || !canAccess()) return@launch
                val status = (error as? HttpException)?.code()
                val message = when (status) {
                    401 -> "La sesión no está vigente. Vuelve a iniciar sesión."
                    403 -> "Tu cuenta no tiene permiso para administrar usuarios."
                    404, 409 -> "El usuario o el proyecto cambió. Vuelve a consultar antes de continuar."
                    429 -> "Hay demasiadas solicitudes. Espera un momento y vuelve a intentar."
                    else -> when {
                        mutation -> "No se pudo confirmar el cambio. Vuelve a consultar antes de repetirlo."
                        error is IOException -> "Sin conexión. Vuelve a intentar cuando se restablezca."
                        else -> "No se pudo cargar la administración de usuarios."
                    }
                }
                if (status == 401 || status == 403) {
                    state.value = AdminState(open = true, error = message)
                } else {
                    state.update { it.copy(error = message, detailsLoaded = it.detailsLoaded && !mutation) }
                }
            } finally {
                if (generation == currentGeneration) {
                    if (canAccess()) state.update { it.copy(busy = false) } else state.value = AdminState()
                }
            }
        }
    }
}
