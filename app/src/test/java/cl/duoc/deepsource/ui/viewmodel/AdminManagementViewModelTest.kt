package cl.duoc.deepsource.ui.viewmodel

import androidx.lifecycle.viewModelScope
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.remote.AdminAccount
import cl.duoc.deepsource.data.remote.AdminAccountPage
import cl.duoc.deepsource.data.remote.AdminApi
import cl.duoc.deepsource.data.remote.AdminAssignments
import cl.duoc.deepsource.data.remote.AdminProject
import cl.duoc.deepsource.data.remote.AssignmentUpdate
import cl.duoc.deepsource.data.remote.RoleUpdate
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.UserRole
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@OptIn(ExperimentalCoroutinesApi::class)
class AdminManagementViewModelTest {
    private val owner = User("admin", "Admin", "admin@example.test", UserRole.ADMIN)
    private val target = AdminAccount("member", "María", "member@example.test", UserRole.COLLABORATOR, true, false)
    private val session = MutableStateFlow<Session>(Session.Verified(owner))
    private val api = TestAdminApi()
    private lateinit var model: AdminManagementViewModel
    private val state get() = model.uiState.value

    @Before fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        model = AdminManagementViewModel(owner.id, session, api)
    }

    @After fun cleanup() {
        model.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test fun pagingAndSearchCanAdvancePastAnEmptyPage() {
        model.open()
        model.search("  María  ")
        assertTrue(state.accounts.isEmpty())
        assertEquals("page-2", state.next)
        model.nextPage()
        assertEquals(listOf(target), state.accounts)
        assertEquals(listOf("" to null, "María" to null, "María" to "page-2"), api.directoryRequests)
        assertNull(state.next)
    }

    @Test fun requiresConfirmationAndKeepsAssignmentsAndTheDirectoryCoherent() {
        model.open()
        model.select(target.uid)
        model.proposeRole(UserRole.SUPERVISOR)
        assertTrue(api.writes.isEmpty())
        model.cancelConfirmation()
        model.confirm()
        assertTrue(api.writes.isEmpty())
        model.proposeRole(UserRole.SUPERVISOR)
        model.confirm()
        model.confirm()
        assertEquals(UserRole.SUPERVISOR, state.selected?.role)
        assertEquals(UserRole.SUPERVISOR, state.accounts.single().role)

        model.proposeAssignment("active")
        assertEquals(setOf("archived"), state.assigned)
        model.confirm()
        assertEquals(setOf("active", "archived"), state.assigned)
        model.proposeAssignment("archived")
        model.confirm()
        assertEquals(setOf("active"), state.assigned)
        model.proposeAssignment("archived")
        model.confirm()
        assertEquals(listOf("member:SUPERVISOR", "active:member:true", "archived:member:false"), api.writes)
    }

    @Test fun rejectsOtherRolesAndClosesOnRevocationBeforeConfirmation() {
        val unacceptable = UserRole.entries.filter { it != UserRole.ADMIN }.map { Session.Verified(owner.copy(role = it)) } +
            listOf(Session.SignedOut, Session.Unverified(owner.email), Session.Verified(owner.copy(id = "other-admin")))
        unacceptable.forEach {
            session.value = it
            model.open()
            model.search("María")
            model.select(target.uid)
            model.proposeRole(UserRole.ADMIN)
            model.proposeAssignment("active")
            model.confirm()
            assertFalse(state.open)
        }
        assertTrue(api.directoryRequests.isEmpty())
        session.value = Session.Verified(owner)
        model.open()
        model.select(target.uid)
        model.proposeRole(UserRole.ADMIN)
        session.value = Session.Verified(owner.copy(role = UserRole.PROJECT_MANAGER))
        model.confirm()
        assertEquals(AdminState(), state)
        assertTrue(api.writes.isEmpty())
    }

    @Test fun ignoresDirectoryDataWhenSessionChangesDuringRequest() {
        val pending = CompletableDeferred<AdminAccountPage>()
        api.delayedDirectory = pending
        model.open()
        assertTrue(state.busy)
        session.value = Session.SignedOut
        pending.complete(AdminAccountPage(listOf(target), null))
        assertEquals(AdminState(), state)
    }

    private inner class TestAdminApi : AdminApi {
        val directoryRequests = mutableListOf<Pair<String, String?>>()
        val writes = mutableListOf<String>()
        var delayedDirectory: CompletableDeferred<AdminAccountPage>? = null
        override suspend fun accounts(query: String, cursor: String?): AdminAccountPage {
            directoryRequests += query to cursor
            delayedDirectory?.let { return it.await() }
            if (query.isNotBlank() && cursor == null) return AdminAccountPage(emptyList(), "page-2")
            return AdminAccountPage(listOf(target), null)
        }
        override suspend fun projects() = listOf(AdminProject("active", "Activo", false), AdminProject("archived", "Archivado", true))
        override suspend fun assignments(uid: String) = AdminAssignments(target, listOf("archived"))
        override suspend fun setRole(uid: String, request: RoleUpdate) { writes += "$uid:${request.role.name}" }
        override suspend fun setAssignment(projectId: String, uid: String, request: AssignmentUpdate) {
            writes += "$projectId:$uid:${request.assigned}"
        }
    }
}
