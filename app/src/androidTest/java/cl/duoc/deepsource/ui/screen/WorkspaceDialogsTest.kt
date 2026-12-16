package cl.duoc.deepsource.ui.screen

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.remote.*
import cl.duoc.deepsource.data.repository.testRepository
import cl.duoc.deepsource.domain.model.RegistrationDates
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.UserRole
import cl.duoc.deepsource.notification.TimeEntryNotifier
import cl.duoc.deepsource.ui.component.DialogBackdropHost
import cl.duoc.deepsource.ui.theme.DeepSourceTheme
import cl.duoc.deepsource.ui.viewmodel.AdminManagementViewModel
import cl.duoc.deepsource.ui.viewmodel.WorkspaceViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class WorkspaceDialogsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun opensProjectHistoryTaskRemovalAndProjectConfirmations() = withWorkspace { workspace, date ->
        show { ProjectsScreen(workspace, {}, {}) }
        compose.waitUntil(5_000) { workspace.uiState.value.isAdmin }
        assertBalanced(compose.onNodeWithText("Actualizar catálogo"), compose.onNodeWithTag("create-project"))
        val catalog = compose.onNode(hasScrollToIndexAction())
        catalog.performScrollToNode(hasText("Terminar"))
        click("Terminar")
        compose.onNodeWithText("Terminar proyecto").assertIsDisplayed()
        click("Cancelar")

        catalog.performScrollToNode(hasText("Proyecto Atlas"))
        compose.onNodeWithText("Proyecto Atlas").performTouchInput { longClick() }
        compose.onNodeWithText("Editar proyecto").performScrollTo()
        assertBalanced(compose.onNodeWithText("Editar proyecto"), compose.onNodeWithText("Eliminar proyecto"))
        compose.onNodeWithText(date, substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Resumen del registro").assertIsDisplayed()
        click("Volver al historial")
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and
            hasAnyDescendant(hasText("Tareas"))).performScrollTo()
        compose.onNode(hasText("Tareas") and isSelectable()).performScrollTo().assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        val editTask = compose.onNodeWithTag("edit-task-general-project-1")
        val deleteTask = compose.onNodeWithTag("delete-task-general-project-1")
        editTask.performScrollTo()
        assertBalanced(editTask, deleteTask)
        deleteTask.performScrollTo().performClick()
        compose.onNodeWithTag("confirm-remove-task").assertIsDisplayed()
        click("Cancelar")
        click("Eliminar proyecto")
        compose.onNodeWithText("Eliminar proyecto").assertIsDisplayed()
        click("Cancelar")
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    @Test
    fun keepsRegistrationValuesWhileClosingBothPickers() = withWorkspace { workspace, _ ->
        workspace.setHours("01")
        show { RegisterTimeScreen(workspace, {}, {}) }
        compose.waitUntil(5_000) { !workspace.uiState.value.isLoading }
        click("Proyecto Atlas")
        compose.onNodeWithText("Cambiar proyecto").assertIsDisplayed()
        click("Cancelar")
        click("01")
        compose.onNodeWithText("Seleccionar horas").assertIsDisplayed()
        click("Continuar")
        compose.onNodeWithText("Seleccionar minutos").assertIsDisplayed()
        click("Atrás")
        click("Cancelar")
        compose.onNodeWithText("01").assertExists()
    }

    @Test
    fun cancelsNestedRoleAndAssignmentConfirmationsWithoutLosingSelection() {
        val admin = User("admin", "Admin", "admin@example.test", role = UserRole.ADMIN)
        val account = AdminAccount("colaborador", "Cuenta de prueba", "cuenta@example.test",
            UserRole.COLLABORATOR, emailVerified = true, disabled = false)
        val project = AdminProject("atlas", "Atlas", false)
        val api = object : AdminApi {
            override suspend fun accounts(query: String, cursor: String?) = AdminAccountPage(listOf(account), null)
            override suspend fun assignments(uid: String) = AdminAssignments(account, emptyList())
            override suspend fun projects() = listOf(project)
            override suspend fun setRole(uid: String, request: RoleUpdate) = error("No debe guardar")
            override suspend fun setAssignment(projectId: String, uid: String, request: AssignmentUpdate) =
                error("No debe guardar")
        }
        val administration = AdminManagementViewModel(admin.id, MutableStateFlow(Session.Verified(admin)), api)
        show { AdminManagementDialog(administration) }
        compose.runOnIdle { administration.open() }
        compose.waitUntil(5_000) { administration.uiState.value.accounts.isNotEmpty() }
        compose.runOnIdle { administration.select(account.uid) }
        compose.waitUntil(5_000) { administration.uiState.value.detailsLoaded }

        compose.runOnIdle { administration.proposeRole(UserRole.SUPERVISOR) }
        compose.onNodeWithText("Confirmar cambio de rol").assertIsDisplayed()
        click("Cancelar")
        compose.runOnIdle { administration.proposeAssignment(project.id) }
        compose.onNodeWithText("Confirmar asignación").assertIsDisplayed()
        click("Cancelar")
        compose.onNodeWithText(account.name).assertExists()
        click("Cerrar")
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { DeepSourceTheme { DialogBackdropHost(Modifier.fillMaxSize()) { content() } } }
    }

    private fun click(text: String) {
        val button = compose.onNode(hasText(text) and hasClickAction())
        if (!button.isDisplayed()) button.performScrollTo()
        button.performClick()
    }

    private fun assertBalanced(first: SemanticsNodeInteraction, second: SemanticsNodeInteraction) {
        val a = first.getUnclippedBoundsInRoot()
        val b = second.getUnclippedBoundsInRoot()
        val width = a.right - a.left
        val height = a.bottom - a.top
        assertEquals(width.value, (b.right - b.left).value, 0.5f)
        assertEquals(height.value, (b.bottom - b.top).value, 0.5f)
        assertTrue(width >= 47.5.dp && height >= 47.5.dp)
        assertTrue(a.right <= b.left || a.bottom <= b.top)
    }

    private fun withWorkspace(test: (WorkspaceViewModel, String) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, DeepSourceDatabase::class.java).build()
        try {
            val repository = testRepository(database)
            val date = RegistrationDates().defaultDate.toString()
            runBlocking {
                repository.seedIfNeeded()
                repository.addTimeEntry("project-1", "user-admin", 30, date, "Horas de prueba", "general-project-1")
            }
            val workspace = WorkspaceViewModel(repository,
                SavedStateHandle(mapOf("currentUserId" to "user-admin", "userId" to "user-admin")),
                {}, TimeEntryNotifier { _, _ -> false }, context)
            test(workspace, date)
        } finally {
            database.close()
        }
    }
}
