package cl.duoc.deepsource.ui.screen

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cl.duoc.deepsource.BuildConfig
import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.remote.AdminApi
import cl.duoc.deepsource.data.remote.AssignmentUpdate
import cl.duoc.deepsource.data.remote.Backend
import cl.duoc.deepsource.data.remote.NetworkClients
import cl.duoc.deepsource.data.remote.ProjectDto
import cl.duoc.deepsource.data.remote.ProjectsApi
import cl.duoc.deepsource.data.remote.TasksApi
import cl.duoc.deepsource.data.repository.CatalogRepository
import cl.duoc.deepsource.data.repository.DeepSourceRepository
import cl.duoc.deepsource.data.repository.WorklogSync
import cl.duoc.deepsource.data.repository.liveAdmin
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.UserRole
import cl.duoc.deepsource.navigation.AppDestination
import cl.duoc.deepsource.notification.TimeEntryNotifier
import cl.duoc.deepsource.ui.DeepSourceContent
import cl.duoc.deepsource.ui.theme.DeepSourceTheme
import cl.duoc.deepsource.ui.viewmodel.WorkspaceViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
class WorkspaceLoadingLiveTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun resolvesLoadingRetriesAndCancelsAnOldAccountsRequest() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("deepSourceLive") == "true")
        check(BuildConfig.DEBUG && BuildConfig.AUTH_PROJECT == "demo-deepsource" && BuildConfig.AUTH_EMULATOR_HOST.isNotBlank())
        val context = instrumentation.targetContext
        val auth = FirebaseAuthRepository.get(context)
        val fixtures = JSONObject(String(Base64.decode(checkNotNull(args.getString("eftRoleFixtures")), Base64.DEFAULT), Charsets.UTF_8))
        val emails = fixtures.getJSONArray("fixtures").let { accounts ->
            (0 until accounts.length()).associate {
                val row = accounts.getJSONObject(it)
                UserRole.valueOf(row.getString("role")) to row.getString("email")
            }
        }
        val roleWithEmptyCatalog = UserRole.SUPERVISOR
        val admin = runBlocking { liveAdmin(auth) }
        val adminProjects = NetworkClients.projects(auth, admin.id)
        val directory = NetworkClients.backend(Backend.PROJECTS, auth, admin.id).create(AdminApi::class.java)
        val suffix = UUID.randomUUID().toString().take(8)
        val a = ProjectDto("loading-a-$suffix", "Proyecto exclusivo A $suffix", "Datos de prueba", "QA", 60, 0, false)
        val b = a.copy(id = "loading-b-$suffix", name = "Proyecto exclusivo B $suffix")
        val (fixtureUids, originalAssignments) = runBlocking {
            val uids = emails.filterKeys { it != UserRole.ADMIN }.mapValues {
                directory.accounts(it.value, null).users.single().uid
            }
            for ((project, role) in listOf(a to UserRole.PROJECT_MANAGER, b to UserRole.COLLABORATOR)) {
                adminProjects.create(project)
                directory.setAssignment(project.id, uids.getValue(role), AssignmentUpdate(true))
            }
            val emptyUid = uids.getValue(roleWithEmptyCatalog)
            val assigned = directory.assignments(emptyUid).projectIds
            val archived = directory.projects().filter { it.archived }.map { it.id }.toSet()
            check(assigned.none { it in archived })
            for (id in assigned) {
                directory.setAssignment(id, emptyUid, AssignmentUpdate(false))
            }
            uids to assigned
        }
        auth.signOut()
        val network = MutableStateFlow(true)
        val observeNetwork: (Context) -> MutableStateFlow<Boolean> = { network }
        val firstA = Gate()
        val firstB = Gate()
        val taskB = Gate()
        val controls = mapOf(
            UserRole.PROJECT_MANAGER to Control(firstA),
            UserRole.COLLABORATOR to Control(firstB),
            roleWithEmptyCatalog to Control().apply { offline = true }
        )
        val databases = mutableMapOf<String, DeepSourceDatabase>()
        val showWorkspace = mutableStateOf(true)
        fun login(role: UserRole): User = runBlocking {
            auth.signOut()
            auth.signIn(emails.getValue(role), fixtures.getString("password"))
            withTimeout(10_000) {
                (auth.session.first { it is Session.Verified && it.user.role == role } as Session.Verified).user
            }
        }

        try {
            compose.setContent {
                if (showWorkspace.value) DeepSourceTheme {
                    DeepSourceContent(auth, AppDestination.Projects.route, null, workspaceFactory = { account ->
                        viewModelFactory {
                            initializer {
                                val db = databases.getValue(account.id)
                                val projectApi = NetworkClients.projects(auth, account.id)
                                val taskApi = NetworkClients.tasks(auth, account.id)
                                val control = controls.getValue(account.role)
                                val projects = object : ProjectsApi by projectApi {
                                    override suspend fun list(includeArchived: Boolean): List<ProjectDto> {
                                        control.gate?.waitForRelease()
                                        if (control.offline) throw IOException("Simulated local connectivity loss")
                                        return projectApi.list(includeArchived)
                                    }
                                }
                                val tasks = object : TasksApi by taskApi {
                                    override suspend fun list(projectId: String, includeArchived: Boolean) =
                                        taskApi.list(projectId, includeArchived).also {
                                            if (projectId == b.id) taskB.waitForRelease()
                                        }
                                }
                                val worklog = WorklogSync(db, NetworkClients.workspace(auth, account.id), account.id)
                                WorkspaceViewModel(DeepSourceRepository(db, account), SavedStateHandle(), {},
                                    TimeEntryNotifier { _, _ -> false }, context, CatalogRepository(db, projects, tasks, worklog),
                                    account = account, auth = auth, worklog = worklog)
                            }
                        }
                    }, observeNetwork = observeNetwork)
                }
            }
            fun prepare(role: UserRole, cached: ProjectDto? = null) = runBlocking {
                // The directory uses the existing synthetic pilot fixtures. Open the proper Room before exposing the session.
                val uid = fixtureUids.getValue(role)
                val database = Room.inMemoryDatabaseBuilder(context, DeepSourceDatabase::class.java).build()
                if (cached != null) database.dao().upsertProject(cached.toEntity(0))
                databases[uid] = database
            }
            prepare(UserRole.PROJECT_MANAGER)
            login(UserRole.PROJECT_MANAGER)
            waitForSkeleton("project")
            compose.onNodeWithText("No hay proyectos activos.").assertDoesNotExist()
            capture("proyectos-en-carga")
            firstA.release.complete(Unit)
            waitForCard(a.name)
            compose.onNodeWithTag("skeleton-project").assertDoesNotExist()
            compose.waitUntilDoesNotExist(hasText("Actualizando…"), 12_000)

            val lateA = Gate()
            controls.getValue(UserRole.PROJECT_MANAGER).gate = lateA
            refreshCatalog()
            compose.waitUntil(12_000) { lateA.started.isCompleted }
            compose.onNodeWithText("Actualizando…").assertExists()
            waitForCard(a.name)

            prepare(UserRole.COLLABORATOR, b)
            login(UserRole.COLLABORATOR)
            waitForCard(b.name)
            compose.waitUntil(12_000) { lateA.cancelled.isCompleted }
            assertTrue(lateA.cancelled.isCompleted)
            lateA.release.complete(Unit)
            compose.onNodeWithText(a.name).assertDoesNotExist()
            val longClick = SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)
            compose.onNode(hasText(b.name) and longClick).performSemanticsAction(SemanticsActions.OnLongClick)
            waitForSkeleton("history")
            capture("historial-en-carga")
            action("Participantes").performScrollTo().performClick()
            waitForSkeleton("participant")
            capture("participantes-en-carga")
            action("Tareas").performScrollTo().performClick()
            waitForSkeleton("task")
            capture("tareas-en-carga")
            firstB.release.complete(Unit)
            taskB.release.complete(Unit)
            waitForText("Trabajo general")
            action("✕").performClick()
            compose.waitUntilDoesNotExist(isDialog(), 10_000)
            compose.waitUntilDoesNotExist(hasText("Actualizando…"), 12_000)

            val bControl = controls.getValue(UserRole.COLLABORATOR)
            bControl.offline = true
            network.value = false
            waitForText("Sin conexión · Mostrando datos guardados.")
            waitForCard(b.name)
            bControl.offline = false
            network.value = true
            compose.waitUntilDoesNotExist(hasText("Sin conexión · Mostrando datos guardados."), 15_000)
            waitForCard(b.name)

            action("Perfil").performClick()
            val logout = hasText("Cerrar sesión", substring = false) and hasClickAction()
            compose.waitUntilAtLeastOneExists(logout, 12_000)
            compose.onNode(logout).performScrollTo().assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
            val confirmation = logout and hasAnyAncestor(isDialog())
            compose.waitUntilExactlyOneExists(confirmation, 12_000)
            compose.onNode(confirmation).performSemanticsAction(SemanticsActions.OnClick)
            waitForText("Forgot password?")
            compose.onNodeWithText(b.name).assertDoesNotExist()

            prepare(roleWithEmptyCatalog)
            login(roleWithEmptyCatalog)
            waitForText("Sin conexión. Vuelve a intentar cuando se restablezca.")
            compose.onNodeWithText("No hay proyectos activos.").assertDoesNotExist()
            compose.onNodeWithText(b.name).assertDoesNotExist()
            controls.getValue(roleWithEmptyCatalog).offline = false
            refreshCatalog()
            waitForText("No hay proyectos activos.")
        } finally {
            auth.signOut()
            compose.waitUntilAtLeastOneExists(hasText("Forgot password?"), 12_000)
            compose.runOnIdle { showWorkspace.value = false }
            runBlocking {
                liveAdmin(auth)
                for (id in originalAssignments) {
                    directory.setAssignment(id, fixtureUids.getValue(roleWithEmptyCatalog), AssignmentUpdate(true))
                }
                auth.signOut()
            }
            // Removing the account subtree cancels its collectors before Room is closed.
            compose.waitForIdle()
            databases.values.forEach(DeepSourceDatabase::close)
        }
    }

    private class Gate {
        val release = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        suspend fun waitForRelease() {
            started.complete(Unit)
            try {
                release.await()
            } catch (error: kotlinx.coroutines.CancellationException) {
                cancelled.complete(Unit)
                throw error
            }
        }
    }

    private class Control(@Volatile var gate: Gate? = null) {
        @Volatile var offline = false
    }

    private fun action(text: String) = compose.onNode(hasText(text, substring = false) and hasClickAction())
    private fun waitForText(text: String) = compose.waitUntilAtLeastOneExists(hasText(text), 15_000)

    private fun waitForSkeleton(kind: String) {
        compose.waitUntilAtLeastOneExists(hasTestTag("skeleton-$kind"), 15_000)
        compose.onNodeWithTag("skeleton-$kind").performScrollTo().assertIsDisplayed()
    }

    private fun waitForCard(name: String) {
        scrollProjectsTo(name)
        compose.onNodeWithText(name).assertIsDisplayed()
    }

    private fun refreshCatalog() {
        scrollProjectsTo("Actualizar catálogo")
        action("Actualizar catálogo").performClick()
    }

    private fun scrollProjectsTo(name: String) {
        val list = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        compose.waitUntil(15_000) {
            runCatching {
                compose.onNode(list).performScrollToNode(hasText(name))
                true
            }.getOrDefault(false)
        }
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("eftLoadingEvidence") != "true") return
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        compose.waitForIdle()
        instrumentation.waitForIdleSync()
        val folder = checkNotNull(instrumentation.targetContext.getExternalFilesDir("final-improvements-stage4"))
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
    }

}

