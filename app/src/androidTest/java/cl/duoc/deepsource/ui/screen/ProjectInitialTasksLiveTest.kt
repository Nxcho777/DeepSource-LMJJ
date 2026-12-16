package cl.duoc.deepsource.ui.screen

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cl.duoc.deepsource.BuildConfig
import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.local.SeedStateEntity
import cl.duoc.deepsource.data.remote.CreateProjectWithTasks
import cl.duoc.deepsource.data.remote.NetworkClients
import cl.duoc.deepsource.data.remote.ProjectsApi
import cl.duoc.deepsource.data.repository.CatalogRepository
import cl.duoc.deepsource.data.repository.liveAdmin
import cl.duoc.deepsource.data.repository.testRepository
import cl.duoc.deepsource.navigation.AppDestination
import cl.duoc.deepsource.notification.TimeEntryNotifier
import cl.duoc.deepsource.ui.DeepSourceContent
import cl.duoc.deepsource.ui.theme.DeepSourceTheme
import cl.duoc.deepsource.ui.viewmodel.WorkspaceViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
class ProjectInitialTasksLiveTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun editsCancelsAndRetriesDraftsAgainstTheEmulator() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("deepSourceLive") == "true")
        check(BuildConfig.DEBUG && BuildConfig.AUTH_PROJECT == "demo-deepsource" && BuildConfig.AUTH_EMULATOR_HOST.isNotBlank())
        val context = instrumentation.targetContext
        val auth = FirebaseAuthRepository.get(context)
        val account = runBlocking { liveAdmin(auth) }
        val projects = NetworkClients.projects(auth, account.id)
        val tasks = NetworkClients.tasks(auth, account.id)
        val suffix = UUID.randomUUID().toString().take(8)
        val multi = "Proyecto con tareas $suffix"
        val abandoned = "Proyecto cancelado $suffix"
        val obsoleteTask = "Tarea retirada $suffix"
        val discardedTask = "Tarea cancelada $suffix"
        val requests = java.util.concurrent.CopyOnWriteArrayList<CreateProjectWithTasks>()
        val failFirstResponse = object : ProjectsApi by projects {
            override suspend fun createWithTasks(request: CreateProjectWithTasks) = projects.createWithTasks(request).also {
                requests += request
                if (request.project.name == multi && requests.count { it.project.name == multi } == 1) {
                    throw IOException("Synthetic response loss after committing to Emulator Suite")
                }
            }
        }
        val database = Room.inMemoryDatabaseBuilder(context, DeepSourceDatabase::class.java).build()
        try {
            val local = testRepository(database)
            runBlocking {
                local.seedIfNeeded()
                local.setAccount(account)
                database.dao().markSeeded(SeedStateEntity(2))
            }
            val vm = WorkspaceViewModel(local, SavedStateHandle(mapOf("currentUserId" to account.id, "userId" to account.id)),
                {}, TimeEntryNotifier { _, _ -> false }, context, CatalogRepository(database, failFirstResponse, tasks))
            compose.setContent {
                DeepSourceTheme {
                    DeepSourceContent(auth, AppDestination.Projects.route, null,
                        workspaceFactory = { viewModelFactory { initializer { vm } } })
                }
            }
            compose.waitUntil(15_000) { !vm.uiState.value.isLoading }

            openForm(abandoned)
            addTask(discardedTask)
            click("Cancelar")
            compose.waitUntilDoesNotExist(isDialog(), 10_000)
            assertEquals(0, requests.size)
            runBlocking {
                assertFalse(projects.list().any { it.name == abandoned })
                assertFalse(tasks.listAll().any { it.name == discardedTask })
            }

            val defaultName = "Proyecto predeterminado $suffix"
            openForm(defaultName)
            compose.onNodeWithText("Si no añades tareas", substring = true).performScrollTo().assertIsDisplayed()
            submitProject()
            compose.waitUntilDoesNotExist(isDialog(), 15_000)
            assertEquals(listOf("Trabajo general" to 2400), remoteTasks(projects, tasks, defaultName))

            openForm(multi)
            click("+ Añadir tarea")
            field("Horas estimadas", editor = true).performTextReplacement("0")
            click("Añadir tarea")
            compose.onNodeWithText("Ingresa un nombre de entre 1 y 255 caracteres.", substring = true).assertExists()
            compose.onNodeWithText("Ingresa entre 1 y 100000 horas.", substring = true).assertExists()
            field("Nombre de la tarea", editor = true).performTextInput("Planificación")
            field("Descripción", editor = true).performTextInput("Trabajo inicial")
            field("Horas estimadas", editor = true).performTextReplacement("2")
            click("Añadir tarea")
            awaitProjectForm()
            addTask(obsoleteTask)
            compose.onAllNodesWithTag("remove-initial-task").onLast().performScrollTo().performClick()
            compose.onNodeWithText(obsoleteTask).assertDoesNotExist()
            compose.onNodeWithTag("edit-initial-task").performScrollTo().performClick()
            field("Nombre de la tarea", editor = true).performTextReplacement("Diseño")
            field("Horas estimadas", editor = true).performTextReplacement("3")
            click("Guardar cambios")
            awaitProjectForm()
            addTask("Implementación", "2")
            compose.onNodeWithText("Total estimado de tareas · 5 h").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Implementación").performScrollTo().assertIsDisplayed()
            screenshot()
            submitProject()
            compose.waitUntilAtLeastOneExists(hasText("Sin conexión al catálogo", substring = true), 15_000)
            field("Nombre del proyecto").assertTextContains(multi)
            compose.onNodeWithText("Diseño").assertExists()
            compose.onNodeWithText("Implementación").assertExists()
            submitProject()
            compose.waitUntilDoesNotExist(isDialog(), 15_000)
            val attempts = requests.filter { it.project.name == multi }
            assertEquals(2, attempts.size)
            assertEquals(attempts[0], attempts[1])
            assertEquals(listOf("Diseño" to 180, "Implementación" to 120), remoteTasks(projects, tasks, multi))
            assertEquals(listOf("Trabajo general" to 2400), remoteTasks(projects, tasks, defaultName))
        } finally {
            auth.signOut()
            database.close()
        }
    }

    private fun openForm(name: String) {
        compose.onNodeWithTag("create-project").performScrollTo().performClick()
        field("Nombre del proyecto").performTextInput(name)
        field("Cliente o empresa").performTextInput("Cliente QA")
        field("Descripción").performTextInput("Proyecto para verificar tareas iniciales")
    }

    private fun addTask(name: String, hours: String = "1") {
        click("+ Añadir tarea")
        field("Nombre de la tarea", editor = true).performTextInput(name)
        field("Horas estimadas", editor = true).performTextReplacement(hours)
        click("Añadir tarea")
        awaitProjectForm()
    }

    private fun field(label: String, editor: Boolean = false): SemanticsNodeInteraction {
        val matcher = hasSetTextAction() and hasText(label)
        val scope = hasAnyAncestor(hasTestTag("task-editor"))
        return compose.onNode(matcher and if (editor) scope else !scope).performScrollTo()
    }

    private fun submitProject() =
        compose.onNode(hasText("Crear proyecto") and hasClickAction() and hasAnyAncestor(isDialog()))
            .performScrollTo().performClick()

    private fun click(text: String) =
        compose.onNode(hasText(text, substring = false) and hasClickAction()).performScrollTo().performClick()

    private fun awaitProjectForm() = compose.waitUntilDoesNotExist(hasTestTag("task-editor"), 10_000)

    private fun remoteTasks(projects: ProjectsApi, tasks: cl.duoc.deepsource.data.remote.TasksApi, name: String) = runBlocking {
        val project = projects.list().single { it.name == name }
        tasks.list(project.id, true).map { it.name to it.estimatedMinutes }.sortedBy { it.first }
    }

    private fun screenshot() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        compose.waitForIdle()
        instrumentation.waitForIdleSync()
        val directory = checkNotNull(instrumentation.targetContext.getExternalFilesDir("final-improvements-stage2"))
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            File(directory, "formulario-tareas.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
    }
}
