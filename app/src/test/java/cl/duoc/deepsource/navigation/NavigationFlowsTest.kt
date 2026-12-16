package cl.duoc.deepsource.navigation

import cl.duoc.deepsource.data.repository.testRepository

import android.provider.Settings
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.room.Room
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.repository.DeepSourceRepository
import cl.duoc.deepsource.notification.TimeEntryNotifier
import cl.duoc.deepsource.ui.WidgetNavigationRequest
import cl.duoc.deepsource.ui.DeepSourceContent
import cl.duoc.deepsource.ui.AccountWorkspaceStore
import cl.duoc.deepsource.data.auth.AuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.domain.model.User
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.MutableStateFlow
import cl.duoc.deepsource.ui.theme.DeepSourceTheme
import cl.duoc.deepsource.ui.viewmodel.WorkspaceViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.*
import org.junit.Assert.assertEquals
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w411dp-h891dp")
@OptIn(ExperimentalCoroutinesApi::class)
class NavigationFlowsTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var database: DeepSourceDatabase
    private lateinit var workspace: WorkspaceViewModel
    private val request = mutableStateOf<WidgetNavigationRequest?>(null)

    @Before
    fun createWorkspace() {
        val context = RuntimeEnvironment.getApplication()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        Dispatchers.setMain(UnconfinedTestDispatcher())
        database = Room.inMemoryDatabaseBuilder(context, DeepSourceDatabase::class.java).build()
        workspace = WorkspaceViewModel(testRepository(database), SavedStateHandle(mapOf("currentUserId" to "user-1", "userId" to "user-1")), {},
            TimeEntryNotifier { _, _ -> false }, context)
        runBlocking { withTimeout(5_000) { workspace.uiState.first { !it.isLoading } } }
    }

    @After
    fun closeWorkspace() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun authenticatedTabsAcceptWidgetNavigation() {
        showHost(AppDestination.Projects.route)
        compose.runOnIdle { request.value = WidgetNavigationRequest(1, "project-2") }
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("NUEVO REGISTRO").assertExists()
        assertEquals("project-2", workspace.uiState.value.selectedProjectId)
        compose.runOnIdle { request.value = WidgetNavigationRequest(2, null, AppDestination.Profile.route) }
        compose.mainClock.advanceTimeBy(600)
        compose.onAllNodesWithText("Editar perfil").onFirst().assertExists()
        compose.onNodeWithText("Cerrar sesión").assertExists()
    }

    @Test
    fun tabTransitionsSettleInBothDirections() {
        showHost(AppDestination.Projects.route)
        compose.onNodeWithText("Registro").performClick()
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithText("NUEVO REGISTRO").assertExists()
        compose.onNodeWithText("Perfil", substring = false).performClick()
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithText("Cerrar sesión").assertExists()
        compose.onNodeWithText("NUEVO REGISTRO").assertDoesNotExist()
        compose.onNodeWithText("Proyectos", substring = false).performClick()
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithText("Actualizar catálogo").assertExists()
        compose.onNodeWithTag("create-project").assertDoesNotExist()
        compose.onNodeWithText("Cerrar sesión").assertDoesNotExist()
    }

    @Test
    fun acceptingAReceiptReturnsToActiveProjectsFromEitherCategory() {
        showHost(AppDestination.Projects.route)
        val active = compose.onNodeWithText("Activos ·", substring = true)
        val archived = compose.onNodeWithText("Archivados ·", substring = true)

        for (category in listOf(active, archived)) {
            category.performClick()
            compose.mainClock.advanceTimeByFrame()
            category.assertIsSelected()
            compose.onNodeWithText("Registro").performClick()
            compose.mainClock.advanceTimeBy(800)
            compose.runOnIdle { workspace.saveTimeEntry() }
            compose.onNodeWithText("NUEVO REGISTRO").assertExists()

            // Salir de Registro sin guardar conserva la subpestaña anterior.
            compose.onNodeWithText("Proyectos").performClick()
            compose.mainClock.advanceTimeBy(800)
            category.assertIsSelected()

            compose.onNodeWithText("Registro").performClick()
            compose.mainClock.advanceTimeBy(800)
            compose.runOnIdle {
                workspace.selectProject("project-1")
                val task = workspace.uiState.value.tasks.first { it.projectId == "project-1" }
                workspace.selectTask(task)
                workspace.setHours("01")
                workspace.saveTimeEntry()
            }
            compose.waitUntil(5_000) { workspace.registerState.value.receipt != null }
            compose.mainClock.advanceTimeBy(800)
            compose.onNodeWithText("Aceptar").performClick()
            compose.mainClock.advanceTimeBy(1_200)
            active.assertIsSelected()
            compose.onNodeWithText("NUEVO REGISTRO").assertDoesNotExist()
        }
    }

    @Test
    fun aColdWidgetRequestOpensTheIntendedProject() {
        request.value = WidgetNavigationRequest(1, "project-4")
        showHost(AppDestination.RegisterTime.route)
        compose.onNodeWithText("NUEVO REGISTRO").assertExists()
        assertEquals("project-4", workspace.uiState.value.selectedProjectId)
    }

    @Test
    fun widgetRouteWaitsForVerifiedSessionAndIsRemovedOnLogout() {
        val auth = object : AuthRepository {
            override val session = MutableStateFlow<Session>(Session.SignedOut)
            override suspend fun signIn(email: String, password: String) {}
            override suspend fun register(name: String, email: String, password: String) {}
            override suspend fun sendReset(email: String) {}
            override suspend fun sendVerification() {}
            override suspend fun refresh() {}
            override suspend fun rename(name: String) = error("Not used")
            override fun signOut() { session.value = Session.SignedOut }
            override fun token(uid: String) = error("Not used")
        }
        val user = User("user-1", "Colaborador", "test@example.test")
        compose.setContent {
            DeepSourceTheme {
                DeepSourceContent(auth, AppDestination.RegisterTime.route, WidgetNavigationRequest(1, "project-2"),
                    workspaceFactory = { viewModelFactory { initializer { workspace } } })
            }
        }
        compose.onNodeWithText("LOGIN").assertExists()
        compose.onNodeWithText("NUEVO REGISTRO").assertDoesNotExist()
        compose.runOnIdle { auth.session.value = Session.Unverified(user.email) }
        compose.onNodeWithText("Verifica tu correo").assertExists()
        compose.runOnIdle { auth.session.value = Session.Verified(user) }
        compose.onNodeWithText("NUEVO REGISTRO").assertExists()
        compose.onNodeWithText("LOGIN").assertDoesNotExist()
        compose.onNodeWithText("Verifica tu correo").assertDoesNotExist()
        assertEquals("project-2", workspace.uiState.value.selectedProjectId)
        compose.runOnIdle { auth.signOut() }
        compose.onNodeWithText("LOGIN").assertExists()
        compose.onNodeWithText("NUEVO REGISTRO").assertDoesNotExist()
    }

    @Test
    fun workspaceStoresAreReplacedForRoleChangesAndAccountSwitches() {
        val stores = AccountWorkspaceStore()
        val first = stores.forAccount("first", "COLLABORATOR")
        Assert.assertSame(first, stores.forAccount("first", "COLLABORATOR"))
        val roleChanged = stores.forAccount("first", "SUPERVISOR")
        Assert.assertNotSame(first, roleChanged)
        Assert.assertNotSame(roleChanged, stores.forAccount("second", "SUPERVISOR"))
        stores.clear()
        Assert.assertNotSame(roleChanged, stores.forAccount("first", "SUPERVISOR"))
    }

    private fun showHost(start: String) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            DeepSourceTheme { DeepSourceAuthenticatedContent(workspace, start, request.value, {}) }
        }
        compose.mainClock.advanceTimeBy(600)
    }
}
