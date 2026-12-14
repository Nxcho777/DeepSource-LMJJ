package cl.duoc.deepsource.ui.screen

import android.graphics.Bitmap
import android.util.Base64
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cl.duoc.deepsource.BuildConfig
import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.remote.AdminApi
import cl.duoc.deepsource.data.remote.AssignmentUpdate
import cl.duoc.deepsource.data.remote.Backend
import cl.duoc.deepsource.data.remote.NetworkClients
import cl.duoc.deepsource.data.remote.ProjectDto
import cl.duoc.deepsource.data.remote.TaskDto
import cl.duoc.deepsource.data.remote.TimeUpload
import cl.duoc.deepsource.domain.model.RegistrationDates
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.UserRole
import cl.duoc.deepsource.navigation.AppDestination
import cl.duoc.deepsource.ui.DeepSourceContent
import cl.duoc.deepsource.ui.theme.DeepSourceTheme
import cl.duoc.deepsource.ui.viewmodel.WorkspaceViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.HttpException
import java.io.File
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
class ProjectTasksDetailLiveTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun managesTasksInProjectDetailsAndKeepsHistoryAndRoleBoundaries() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("deepSourceLive") == "true")
        check(BuildConfig.DEBUG && BuildConfig.AUTH_PROJECT == "demo-deepsource" && BuildConfig.AUTH_EMULATOR_HOST.isNotBlank())
        val fixtures = JSONObject(String(Base64.decode(checkNotNull(args.getString("eftRoleFixtures")), Base64.DEFAULT), Charsets.UTF_8))
        val users = fixtures.getJSONArray("fixtures")
        val emails = (0 until users.length()).associate {
            val user = users.getJSONObject(it)
            UserRole.valueOf(user.getString("role")) to user.getString("email")
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val auth = FirebaseAuthRepository.get(context)
        fun login(role: UserRole): User = runBlocking {
            auth.signOut()
            val email = emails.getValue(role)
            auth.signIn(email, fixtures.getString("password"))
            val verified = withTimeout(10_000) {
                auth.session.first { it is Session.Verified && it.user.email == email } as Session.Verified
            }
            assertEquals(role, verified.user.role)
            verified.user
        }

        val admin = login(UserRole.ADMIN)
        val id = "detail-" + UUID.randomUUID()
        val name = "Detalle QA " + id.takeLast(6)
        val taskName = "Tarea de detalle"
        val renamed = "Tarea editada desde detalle"
        val readOnlyTask = "Tarea visible a todos"
        val description = "Descripción de tarea de detalle"
        val logId = UUID.randomUUID().toString()
        val adminTasks = NetworkClients.tasks(auth, admin.id)
        runBlocking {
            NetworkClients.projects(auth, admin.id).create(ProjectDto(id, name, "Proyecto temporal", "Cliente QA", 480, 0, false))
            val directory = NetworkClients.backend(Backend.PROJECTS, auth, admin.id).create(AdminApi::class.java)
            for ((role, email) in emails) if (role != UserRole.ADMIN) {
                val target = directory.accounts(email, null).users.single()
                directory.setAssignment(id, target.uid, AssignmentUpdate(true))
            }
            adminTasks.list(id, false).forEach { adminTasks.delete(id, it.id) }
        }
        compose.setContent {
            DeepSourceTheme {
                DeepSourceContent(auth, AppDestination.Projects.route, null,
                    workspaceFactory = { WorkspaceViewModel.factory(context, it, auth) })
            }
        }
        try {
            openProject(name)
            checkTabLabels()
            compose.onNodeWithText("Aún no hay registros de horas para este proyecto.").assertExists()
            clickTab("Participantes")
            waitForText("Todavía no hay participantes con horas registradas.")
            clickTab("Detalles")
            waitForText("Cliente QA")
            compose.onNodeWithText("Registradas", substring = false).assertExists()
            clickTab("Tareas")
            waitForText("Aún no hay tareas en este proyecto.")
            compose.onNodeWithText("+ Crear nueva tarea").performScrollTo().performClick()
            field("Nombre de la tarea").performTextInput(taskName)
            field("Descripción").performTextInput(description)
            field("Horas estimadas").performTextReplacement("2")
            compose.onNodeWithText("Crear tarea", substring = false).performScrollTo().performClick()
            compose.waitUntilDoesNotExist(hasText("Crear tarea"), 10_000)
            waitForText(taskName)
            val task = runBlocking { adminTasks.list(id, false).single() }
            assertEquals(120, task.estimatedMinutes)
            assertEquals(description, task.description)
            compose.onNodeWithText(description).performScrollTo().assertIsDisplayed()
            screenshot("tareas-admin")

            closeProject()
            val manager = login(UserRole.PROJECT_MANAGER)
            waitForRoleInProjects(UserRole.PROJECT_MANAGER)
            val managerTasks = NetworkClients.tasks(auth, manager.id)
            val history = NetworkClients.workspace(auth, manager.id)
            openProject(name)
            clickTab("Tareas")
            waitForText(taskName)
            compose.onNodeWithTag("edit-task-${task.id}").performScrollTo().performClick()
            field("Nombre de la tarea").performTextReplacement(renamed)
            compose.onNodeWithText("Guardar cambios", substring = false).performScrollTo().performClick()
            compose.waitUntilDoesNotExist(hasText("Guardar cambios"), 10_000)
            compose.waitUntilExactlyOneExists(isDialog(), 10_000)
            waitForText(renamed)
            confirmTaskArchive(task.id, false)
            assertEquals(renamed, runBlocking { managerTasks.get(id, task.id).name })
            runBlocking {
                history.upload(id, logId, TimeUpload(task.id, 30, RegistrationDates().earliest.toString(), "Trabajo asociado"))
            }
            confirmTaskArchive(task.id, true)
            compose.waitUntilDoesNotExist(hasText(renamed), 10_000)
            assertTrue(runBlocking { managerTasks.get(id, task.id).archived })
            assertEquals(task.id, runBlocking { history.worklog(id).entries.single { it.id == logId }.taskId })
            closeProject()
            scrollProjectsTo("Actualizar catálogo")
            compose.onNodeWithText("Actualizar catálogo").performClick()
            openProject(name)
            compose.waitUntilExactlyOneExists(hasText(renamed, substring = true), 15_000)
            compose.onNodeWithText(renamed, substring = true).performScrollTo().performClick()
            waitForText("Resumen del registro")
            compose.onNodeWithText("Trabajo asociado").assertExists()
            compose.onNodeWithText("Volver al historial").performClick()
            clickTab("Participantes")
            compose.onAllNodesWithText("30 min", substring = true).onFirst().assertExists()
            clickTab("Detalles")
            compose.onNodeWithText("Tiempo pendiente").assertExists()
            clickTab("Tareas")
            waitForText("Aún no hay tareas en este proyecto.")
            compose.onNodeWithText("+ Crear nueva tarea").performScrollTo().performClick()
            field("Nombre de la tarea").performTextInput(readOnlyTask)
            compose.onNodeWithText("Crear tarea", substring = false).performScrollTo().performClick()
            compose.waitUntilDoesNotExist(hasText("Crear tarea"), 10_000)
            waitForText(readOnlyTask)
            closeProject()

            for (role in listOf(UserRole.COLLABORATOR, UserRole.SUPERVISOR)) {
                val account = login(role)
                waitForRoleInProjects(role)
                openProject(name)
                clickTab("Tareas")
                waitForText(readOnlyTask)
                compose.onNodeWithText("+ Crear nueva tarea").assertDoesNotExist()
                compose.onNodeWithText("Editar", substring = false).assertDoesNotExist()
                compose.onNodeWithText("Eliminar", substring = false).assertDoesNotExist()
                val api = NetworkClients.tasks(auth, account.id)
                runBlocking {
                    val available = api.list(id, false).single()
                    expectForbidden { api.create(id, TaskDto(UUID.randomUUID().toString(), id, "No autorizada", "", 60)) }
                    expectForbidden { api.update(id, available.id, available.copy(name = "No autorizada")) }
                    expectForbidden { api.delete(id, available.id) }
                }
                if (role == UserRole.COLLABORATOR) screenshot("tareas-solo-lectura")
                closeProject()
            }
        } finally {
            auth.signOut()
        }
    }

    private fun openProject(name: String) {
        scrollProjectsTo(name)
        val longPress = SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)
        compose.onNode(hasText(name) and longPress).assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnLongClick)
        waitForText("Historial")
    }

    private fun scrollProjectsTo(label: String) {
        val list = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        compose.waitUntil(15_000) {
            runCatching {
                compose.onNode(list).performScrollToNode(hasText(label))
                true
            }.getOrDefault(false)
        }
    }

    private fun closeProject() {
        compose.onNodeWithText("✕", substring = false).performClick()
        compose.waitUntilDoesNotExist(isDialog(), 10_000)
    }

    private fun waitForRoleInProjects(role: UserRole) {
        waitForText("Perfil")
        compose.onNodeWithText("Perfil", substring = false).performClick()
        waitForText(role.label)
        compose.onNodeWithText("Proyectos", substring = false).performClick()
    }

    private fun clickTab(name: String) = compose.onNodeWithText(name, substring = false).performScrollTo().performClick()
    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label)).performScrollTo()
    private fun waitForText(name: String) = compose.waitUntilAtLeastOneExists(hasText(name), 15_000)
    private fun checkTabLabels() {
        for (name in listOf("Historial", "Participantes", "Detalles", "Tareas")) {
            compose.onNodeWithText(name, substring = false).performScrollTo().assertIsDisplayed()
        }
    }

    private fun confirmTaskArchive(id: String, confirm: Boolean) {
        compose.onNodeWithTag("delete-task-$id").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        waitForText("Eliminar tarea")
        if (confirm) compose.onNodeWithTag("confirm-remove-task").performClick()
        else compose.onNodeWithText("Cancelar", substring = false).performClick()
        compose.waitUntilDoesNotExist(hasText("Eliminar tarea"), 10_000)
        compose.waitUntilExactlyOneExists(isDialog(), 10_000)
    }

    private suspend fun expectForbidden(operation: suspend () -> Unit) {
        try {
            operation()
            fail("Se esperaba HTTP 403.")
        } catch (error: HttpException) {
            assertEquals(403, error.code())
        }
    }

    private fun screenshot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val output = instrumentation.targetContext.getExternalFilesDir("final-improvements-stage1") ?: return
        val screenshot = instrumentation.uiAutomation.takeScreenshot() ?: return
        try {
            File(output, "$name.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            screenshot.recycle()
        }
    }
}
