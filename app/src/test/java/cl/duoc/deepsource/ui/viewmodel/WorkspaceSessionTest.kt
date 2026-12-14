package cl.duoc.deepsource.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.remote.NetworkClients
import cl.duoc.deepsource.data.remote.ProjectsApi
import cl.duoc.deepsource.data.remote.TasksApi
import cl.duoc.deepsource.data.remote.ProjectDto
import cl.duoc.deepsource.data.repository.CatalogRepository
import cl.duoc.deepsource.data.repository.DeepSourceRepository
import cl.duoc.deepsource.data.repository.WorklogSync
import cl.duoc.deepsource.notification.TimeEntryNotifier
import cl.duoc.deepsource.data.auth.AuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.UserRole
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@OptIn(ExperimentalCoroutinesApi::class)
class WorkspaceSessionTest {
    @Test
    fun catalogAccessDenialHidesCachedProjectsUntilTheServerAuthorizesAgain() = runBlocking {
        val account = User("cache-owner", "Cuenta", "cache@example.test", UserRole.COLLABORATOR)
        val context = RuntimeEnvironment.getApplication()
        val database = Room.inMemoryDatabaseBuilder(context, DeepSourceDatabase::class.java).build()
        val store = androidx.lifecycle.ViewModelStore()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        try {
            MockWebServer().use { server ->
                val dto = ProjectDto("assigned", "Proyecto", "Detalle", "Cliente", 60, 0, false)
                database.dao().upsertProject(dto.toEntity(0))
                server.enqueue(MockResponse().setResponseCode(403))
                val network = NetworkClients.retrofit(server.url("/").toString())
                val catalog = CatalogRepository(database, network.create(ProjectsApi::class.java), network.create(TasksApi::class.java))
                val factory = viewModelFactory {
                    initializer {
                        WorkspaceViewModel(DeepSourceRepository(database, account), SavedStateHandle(), {},
                            TimeEntryNotifier { _, _ -> false }, context, catalog, account = account)
                    }
                }
                val vm = androidx.lifecycle.ViewModelProvider.create(store, factory, CreationExtras.Empty)[WorkspaceViewModel::class]
                val denied = withTimeout(8_000) {
                    vm.uiState.first { !it.isLoading && it.catalogRequest is CatalogRequest.Failed }
                }
                assertTrue(denied.catalogRequest.accessDenied)
                assertTrue(denied.visibleProjects.isEmpty())
                assertEquals("assigned", database.dao().getProject(dto.id)?.id)

                server.enqueue(MockResponse().setResponseCode(503))
                vm.refreshCatalog()
                val unavailable = withTimeout(8_000) {
                    vm.uiState.first { (it.catalogRequest as? CatalogRequest.Failed)?.message?.contains("no está disponible") == true }
                }
                assertTrue(unavailable.catalogRequest.accessDenied)
                assertNull(unavailable.selectedProject)

                server.enqueue(MockResponse().setBody("""
                    [{"id":"assigned","name":"Proyecto","description":"Detalle","client":"Cliente",
                    "totalMinutes":60,"iconIndex":0,"isCompleted":false}]
                """.trimIndent()))
                server.enqueue(MockResponse().setBody("[]"))
                vm.refreshCatalog()
                val recovered = withTimeout(8_000) { vm.uiState.first { it.catalogRequest == CatalogRequest.Ready } }
                assertEquals(listOf(dto.id), recovered.visibleProjects.map { it.id })

                server.enqueue(MockResponse().setBody("""
                    [{"id":"task","projectId":"assigned","name":"Tarea","description":"","estimatedMinutes":60}]
                """.trimIndent()))
                vm.refreshProjectTasks(dto.id)
                withTimeout(8_000) { vm.projectTasksState.first { it?.request == CatalogRequest.Ready } }
                assertEquals(listOf("task"), vm.uiState.value.tasks.map { it.id })
                assertEquals("/api/v1/projects/assigned/tasks?includeArchived=true",
                    List(5) { server.takeRequest() }.last().path)

                server.enqueue(MockResponse().setResponseCode(503))
                vm.refreshProjectTasks(dto.id)
                val taskFailure = withTimeout(8_000) { vm.projectTasksState.first { it?.request is CatalogRequest.Failed } }
                assertFalse(checkNotNull(taskFailure).request.accessDenied)
                assertEquals(listOf("task"), vm.uiState.value.tasks.map { it.id })
            }
        } finally {
            store.clear()
            database.close()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun verifiedAccountInitializesItsOwnWorkspaceWithoutNetwork() = runBlocking {
        val account = User("factory-owner", "Cuenta offline", "factory@example.test", UserRole.PROJECT_MANAGER)
        val auth = object : AuthRepository {
            override val session = MutableStateFlow<Session>(Session.Verified(account))
            override suspend fun signIn(email: String, password: String) = Unit
            override suspend fun register(name: String, email: String, password: String) = Unit
            override suspend fun sendReset(email: String) = Unit
            override suspend fun sendVerification() = Unit
            override suspend fun refresh() = Unit
            override suspend fun rename(name: String): User = throw IOException("offline")
            override fun signOut() { session.value = Session.SignedOut }
            override fun token(uid: String): String {
                assertEquals(account.id, uid)
                throw IOException("offline")
            }
        }
        val context = RuntimeEnvironment.getApplication()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val store = androidx.lifecycle.ViewModelStore()
        val database = Room.inMemoryDatabaseBuilder(context, DeepSourceDatabase::class.java).build()
        try {
            val worklog = WorklogSync(database, checkNotNull(NetworkClients.workspace(auth, account.id)), account.id)
            val catalog = CatalogRepository(database, checkNotNull(NetworkClients.projects(auth, account.id)),
                checkNotNull(NetworkClients.tasks(auth, account.id)), worklog)
            val factory = viewModelFactory {
                initializer {
                    WorkspaceViewModel(DeepSourceRepository(database, account), SavedStateHandle(), {},
                        TimeEntryNotifier { _, _ -> false }, context, catalog, account = account, auth = auth, worklog = worklog)
                }
            }
            val vm = androidx.lifecycle.ViewModelProvider.create(store, factory, CreationExtras.Empty)[WorkspaceViewModel::class]
            val state = withTimeout(8_000) { vm.uiState.first { it.currentUser != null } }
            assertEquals(UserRole.PROJECT_MANAGER, state.currentUser?.role)
            assertTrue(state.canManageTasks)
            assertTrue(state.canRegisterTime)
            vm.selectUser("other")
            assertEquals(account.id, vm.registerState.value.userId)
            vm.selectUser(account.id)
            assertEquals(account.id, vm.registerState.value.userId)
            assertTrue(withTimeout(8_000) { vm.catalogError.first { it != null } }!!.contains("Sin conexión"))
            val rejected = CompletableDeferred<String?>()
            vm.saveProfileName("Nombre") { rejected.complete(it) }
            assertTrue(withTimeout(8_000) { rejected.await() }!!.contains("Sin conexión"))
            auth.signOut()
            val signedOut = CompletableDeferred<String?>()
            vm.saveProfileName("Nombre") { signedOut.complete(it) }
            assertTrue(withTimeout(8_000) { signedOut.await() }!!.contains("sesión"))
        } finally {
            store.clear()
            database.close()
            Dispatchers.resetMain()
        }
    }
}
