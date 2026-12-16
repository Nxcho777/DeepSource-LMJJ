package cl.duoc.deepsource.ui.screen

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cl.duoc.deepsource.BuildConfig
import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import cl.duoc.deepsource.data.remote.NetworkClients
import cl.duoc.deepsource.data.remote.ProjectDto
import cl.duoc.deepsource.data.remote.TimeUpload
import cl.duoc.deepsource.data.repository.liveAdmin
import cl.duoc.deepsource.domain.model.RegistrationDates
import cl.duoc.deepsource.navigation.AppDestination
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
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
class ProjectArchiveLiveTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun archivesZeroAndCompletedProjectsAndKeepsHistoryOutOfTheTimePicker() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("deepSourceLive") == "true")
        check(BuildConfig.DEBUG && BuildConfig.AUTH_PROJECT == "demo-deepsource" && BuildConfig.AUTH_EMULATOR_HOST.isNotBlank())
        val context = instrumentation.targetContext
        val auth = FirebaseAuthRepository.get(context)
        val admin = runBlocking { liveAdmin(auth) }
        val projects = NetworkClients.projects(auth, admin.id)
        val tasks = NetworkClients.tasks(auth, admin.id)
        val worklog = NetworkClients.workspace(auth, admin.id)
        val suffix = UUID.randomUUID().toString()
        val restart = args.getString("eftVerifyArchiveRestart") == "true"
        val nameSuffix = " ${suffix.take(8)}"
        val zero = ProjectDto("zero-$suffix", "QA archivado sin avance$nameSuffix", "Proyecto de prueba", "QA", 60, 0, false)
        val completed = zero.copy(id = "done-$suffix", name = "QA archivado tras completar$nameSuffix")
        val stillActive = zero.copy(id = "active-$suffix", name = "QA activo de control$nameSuffix")
        val note = "Historial anterior al archivo"
        val initial = runBlocking {
            for (project in listOf(zero, completed, stillActive)) projects.create(project)
            val task = tasks.list(completed.id, false).single()
            worklog.upload(completed.id, UUID.randomUUID().toString(),
                TimeUpload(task.id, 60, RegistrationDates().earliest.toString(), note))
            projects.update(completed.id, completed.copy(isCompleted = true))
            projects.list()
        }
        val activeCount = initial.count { !it.archived && !it.isCompleted }
        val completedCount = initial.count { !it.archived && it.isCompleted }
        val archivedCount = initial.count { it.archived }
        try {
            compose.setContent {
                DeepSourceTheme {
                    DeepSourceContent(auth, AppDestination.Projects.route, null,
                        workspaceFactory = { WorkspaceViewModel.factory(context, it, auth) })
                }
            }
            filter("Activos", activeCount).assertIsSelected()
            archive(zero.name)
            filter("Activos", activeCount - 1).assertIsSelected()
            filter("Completados", completedCount).performClick()
            archive(completed.name)
            filter("Completados", completedCount - 1).assertIsSelected()
            filter("Archivados", archivedCount + 2).performClick().assertIsSelected()
            filter("Activos", activeCount - 1).assertIsDisplayed()
            filter("Completados", completedCount - 1).assertIsDisplayed()
            action("Crear proyecto").assertIsDisplayed().assertIsEnabled()
            if (restart) screenshot("filtros-320dp")

            projectCard(zero.name).performSemanticsAction(SemanticsActions.OnClick)
            waitForText("Archivado · Eliminado del catálogo")
            compose.onAllNodesWithText("0%", substring = false).onFirst().assertExists()
            compose.onNodeWithText("Aún no hay registros de horas para este proyecto.").assertExists()
            closeDetail()

            projectCard(completed.name).performSemanticsAction(SemanticsActions.OnClick)
            waitForText("Archivado · Eliminado del catálogo")
            compose.onAllNodesWithText("100%", substring = false).onFirst().assertExists()
            compose.onAllNodesWithText("1 h 00 min", substring = false).onFirst().assertExists()
            compose.onNodeWithText("Editar proyecto").assertDoesNotExist()
            compose.onNodeWithText("Eliminar proyecto").assertDoesNotExist()
            if (restart) screenshot("detalle-archivado-320dp")
            compose.onNodeWithText("Trabajo general", substring = true).performScrollTo().performClick()
            waitForText("Resumen del registro")
            compose.onNodeWithText(note).assertExists()
            action("Volver al historial").performClick()
            action("Participantes").performScrollTo().performClick()
            compose.onAllNodesWithText("1 h 00 min", substring = true).onFirst().assertExists()
            action("Detalles").performScrollTo().performClick()
            compose.onNodeWithText("Archivado", substring = false).assertExists()
            action("Tareas").performScrollTo().performClick()
            waitForText("Trabajo general")
            compose.onNodeWithText("Crear tarea").assertDoesNotExist()
            closeDetail()

            filter("Activos", activeCount - 1).performClick()
            projectCard(stillActive.name).performSemanticsAction(SemanticsActions.OnClick)
            waitForText("Seleccionar tarea")
            action(stillActive.name).performScrollTo().performClick()
            waitForText("Cambiar proyecto")
            compose.onNodeWithText(zero.name).assertDoesNotExist()
            compose.onNodeWithText(completed.name).assertDoesNotExist()
            action("Cancelar").performClick()

            val final = runBlocking { projects.list() }
            assertEquals(true, final.single { it.id == zero.id }.archived)
            assertFalse(final.single { it.id == zero.id }.isCompleted)
            assertEquals(true, final.single { it.id == completed.id }.archived)
            assertEquals(true, final.single { it.id == completed.id }.isCompleted)
            if (restart) {
                val folder = checkNotNull(context.getExternalFilesDir("final-improvements-stage3"))
                File(folder, "restart-counts.txt").writeText(
                    "${activeCount - 1},${completedCount - 1},${archivedCount + 2}\n${completed.name}")
            }
        } finally {
            if (!restart) auth.signOut()
        }
    }

    private fun filter(label: String, count: Int): SemanticsNodeInteraction {
        scrollCatalog(hasText("$label ·", substring = true))
        waitForText("$label · $count")
        return action("$label · $count")
    }

    private fun archive(name: String) {
        val longPress = SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)
        scrollCatalog(hasText(name))
        compose.onNode(hasText(name) and longPress).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnLongClick)
        waitForText("Historial")
        action("Eliminar proyecto").performClick()
        waitForText("Su historial de horas se conserva.", substring = true)
        action("Eliminar").performClick()
        compose.waitUntilDoesNotExist(isDialog(), 10_000)
    }

    private fun projectCard(name: String): SemanticsNodeInteraction {
        scrollCatalog(hasText(name))
        return action(name).assertIsDisplayed()
    }

    private fun scrollCatalog(matcher: SemanticsMatcher) {
        val list = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        compose.waitUntil(15_000) {
            runCatching { compose.onNode(list).performScrollToNode(matcher); true }.getOrDefault(false)
        }
    }

    private fun closeDetail() {
        action("✕").performClick()
        compose.waitUntilDoesNotExist(isDialog(), 10_000)
    }

    private fun action(label: String) = compose.onNode(hasText(label, substring = false) and hasClickAction())

    private fun waitForText(label: String, substring: Boolean = false) =
        compose.waitUntilAtLeastOneExists(hasText(label, substring = substring), 15_000)

    private fun screenshot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        compose.waitForIdle()
        instrumentation.waitForIdleSync()
        val directory = checkNotNull(instrumentation.targetContext.getExternalFilesDir("final-improvements-stage3"))
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
    }
}
