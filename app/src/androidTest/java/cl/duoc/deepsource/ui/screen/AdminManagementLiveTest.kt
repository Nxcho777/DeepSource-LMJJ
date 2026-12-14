package cl.duoc.deepsource.ui.screen

import android.util.Base64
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
import cl.duoc.deepsource.data.remote.RoleUpdate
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

class AdminManagementLiveTest {
    @get:Rule val compose = createComposeRule()

    @Test fun administersUsersFromProfileAndRejectsEveryOtherRole() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("deepSourceLive") == "true")
        check(BuildConfig.DEBUG && BuildConfig.AUTH_PROJECT == "demo-deepsource" && BuildConfig.AUTH_EMULATOR_HOST.isNotBlank())
        val encoded = checkNotNull(arguments.getString("eftRoleFixtures"))
        val fixture = JSONObject(String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8))
        val accounts = fixture.getJSONArray("fixtures")
        val emails = (0 until accounts.length()).associate { index ->
            val account = accounts.getJSONObject(index)
            UserRole.valueOf(account.getString("role")) to account.getString("email")
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val auth = FirebaseAuthRepository.get(context)
        val projectId = fixture.getString("restrictedProjectId")
        val password = fixture.getString("password")

        fun login(role: UserRole): User = runBlocking {
            auth.signOut()
            val email = emails.getValue(role)
            auth.signIn(email, password)
            val verified = withTimeout(10_000) {
                auth.session.first { it is Session.Verified && it.user.email == email } as Session.Verified
            }
            assertEquals(role, verified.user.role)
            verified.user
        }

        val administrator = login(UserRole.ADMIN)
        val api = NetworkClients.backend(Backend.PROJECTS, auth, administrator.id).create(AdminApi::class.java)
        val targetEmail = emails.getValue(UserRole.COLLABORATOR)
        val target = runBlocking { api.accounts(targetEmail, null).users.single() }
        compose.setContent {
            DeepSourceTheme {
                DeepSourceContent(auth, AppDestination.Profile.route, null,
                    workspaceFactory = { WorkspaceViewModel.factory(context, it, auth) })
            }
        }
        try {
            waitForText("Administrar usuarios")
            compose.onNodeWithText("Administrar usuarios").performScrollTo().performClick()
            compose.onNode(hasSetTextAction() and hasText("Nombre, correo o UID")).performTextReplacement(targetEmail)
            compose.onNodeWithText("Buscar").performClick()
            val accountRow = hasText(targetEmail) and hasClickAction() and !hasSetTextAction()
            compose.waitUntil(15_000) { compose.onAllNodes(accountRow).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(accountRow).performClick()
            waitForText("Cambiar rol")
            compose.onNodeWithText("Supervisor", substring = false).performClick()
            waitForText("Confirmar cambio de rol")
            compose.onNodeWithText("Cancelar").performClick()
            assertEquals(UserRole.COLLABORATOR, runBlocking { api.assignments(target.uid).account.role })
            compose.onNodeWithText("Supervisor", substring = false).performClick()
            waitForText("Confirmar cambio de rol")
            compose.onNodeWithText("Confirmar", substring = false).performClick()
            waitForText("Rol actualizado.")
            assertEquals(UserRole.SUPERVISOR, runBlocking { api.assignments(target.uid).account.role })
            compose.onNodeWithText("Colaborador", substring = false).performClick()
            waitForText("Confirmar cambio de rol")
            compose.onNodeWithText("Confirmar", substring = false).performClick()
            waitForText("Rol actualizado.")
            assertEquals(UserRole.COLLABORATOR, runBlocking { api.assignments(target.uid).account.role })

            val projectRow = hasTestTag("admin-project-$projectId")
            compose.onNodeWithTag("admin-list").performScrollToNode(projectRow)
            compose.onNode(hasText("Asignar") and hasAnyAncestor(projectRow)).performClick()
            waitForText("Confirmar asignación")
            compose.onNodeWithText("Confirmar", substring = false).performClick()
            waitForText("Usuario asignado.")
            assertTrue(projectId in runBlocking { api.assignments(target.uid).projectIds })
            compose.onNodeWithTag("admin-list").performScrollToNode(projectRow)
            compose.onNode(hasText("Desasignar") and hasAnyAncestor(projectRow)).performClick()
            waitForText("Confirmar desasignación")
            compose.onNodeWithText("Confirmar", substring = false).performClick()
            waitForText("Asignación retirada.")
            assertFalse(projectId in runBlocking { api.assignments(target.uid).projectIds })
            compose.onNodeWithText("Cerrar", substring = false).performClick()

            for (role in UserRole.entries.filter { it != UserRole.ADMIN }) {
                val user = login(role)
                waitForText(user.email)
                compose.onNodeWithText("Administrar usuarios").assertDoesNotExist()
                val restricted = NetworkClients.backend(Backend.PROJECTS, auth, user.id).create(AdminApi::class.java)
                runBlocking {
                    expectForbidden { restricted.accounts("", null) }
                    expectForbidden { restricted.assignments(target.uid) }
                    expectForbidden { restricted.setRole(target.uid, RoleUpdate(UserRole.ADMIN)) }
                    expectForbidden { restricted.setAssignment(projectId, target.uid, AssignmentUpdate(true)) }
                    expectForbidden { restricted.setAssignment(projectId, target.uid, AssignmentUpdate(false)) }
                }
            }
        } finally {
            auth.signOut()
        }
    }

    private fun waitForText(value: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
    }

    private suspend fun expectForbidden(operation: suspend () -> Unit) {
        try {
            operation()
            fail("Expected HTTP 403")
        } catch (error: HttpException) {
            assertEquals(403, error.code())
        }
    }
}
