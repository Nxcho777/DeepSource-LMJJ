package cl.duoc.deepsource.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import cl.duoc.deepsource.data.auth.AuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.UserRole
import cl.duoc.deepsource.domain.model.registrationPasswordError
import cl.duoc.deepsource.domain.model.validateCatalogFields
import com.google.firebase.auth.FirebaseAuthException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28])
@OptIn(ExperimentalCoroutinesApi::class)
class AuthFormTest {
    private val auth = FakeAuth()
    private val handle = SavedStateHandle()
    private lateinit var viewModel: LoginViewModel

    @Before fun create() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        viewModel = LoginViewModel(handle, auth)
    }
    @After fun cleanup() { Dispatchers.resetMain() }

    @Test fun rejectsMalformedLoginAndNeverPersistsPassword() {
        viewModel.setUsername("incorrecto")
        viewModel.submit()
        assertNotNull(viewModel.uiState.value.usernameError)
        assertNotNull(viewModel.uiState.value.passwordError)
        assertNull(auth.lastEmail)
        viewModel.setUsername("  persona@example.test  ")
        viewModel.setPassword("Contraseña")
        viewModel.togglePasswordVisibility()
        viewModel.setRememberMe(true)
        viewModel.submit()
        assertEquals("persona@example.test", auth.lastEmail)
        assertEquals("persona@example.test", handle.get<String>("email"))
        assertNull(handle.get<String>("password"))
        assertTrue(viewModel.uiState.value.password.isEmpty())
        assertFalse(viewModel.uiState.value.passwordVisible)
        viewModel.signOut()
        assertEquals(Session.SignedOut, viewModel.session.value)
    }

    @Test fun registersAndResendsVerificationWithIndependentFieldFeedback() {
        viewModel.showForm(AuthForm.REGISTER)
        viewModel.setName(" ")
        viewModel.setUsername("persona@example.test")
        viewModel.setPassword("débil")
        viewModel.setConfirmation("otra")
        viewModel.submit()
        assertNotNull(viewModel.uiState.value.nameError)
        assertNotNull(viewModel.uiState.value.passwordError)
        assertNotNull(viewModel.uiState.value.confirmationError)
        viewModel.setName(" Cuenta ")
        viewModel.setPassword("Fuerte123456")
        viewModel.setConfirmation("Fuerte123456")
        viewModel.submit()
        assertTrue(viewModel.uiState.value.passwordError.orEmpty().contains("carácter especial"))
        assertNull(auth.name)
        assertNull(viewModel.uiState.value.confirmationError)
        viewModel.setPassword("Fuerte12345!")
        viewModel.setConfirmation("Fuerte12345!")
        viewModel.submit()
        assertEquals("Cuenta", auth.name)
        assertTrue(viewModel.session.value is Session.Unverified)
        viewModel.resendVerification()
        assertEquals(1, auth.verifications)
        viewModel.checkVerification()
        assertTrue(viewModel.session.value is Session.Verified)
    }

    @Test fun resetHasSameOutcomeForUnknownAccountAndNetworkErrorsAreHandled() {
        viewModel.showForm(AuthForm.RESET)
        viewModel.setUsername("persona@example.test")
        auth.failure = FirebaseAuthException("ERROR_USER_NOT_FOUND", "test")
        viewModel.submit()
        val outcome = viewModel.uiState.value.message
        assertNotNull(outcome)
        auth.failure = null
        viewModel.submit()
        assertEquals(outcome, viewModel.uiState.value.message)
        auth.failure = IOException("offline")
        viewModel.submit()
        assertNotNull(viewModel.uiState.value.loginError)
        viewModel.showForm(AuthForm.LOGIN)
        viewModel.showGoogleHelp()
        assertNotNull(viewModel.uiState.value.message)
    }

    @Test fun registrationPasswordRequiresEveryFirebaseCharacterClassAndLength() {
        assertNull(registrationPasswordError("Fuerte12345!"))
        assertNull(registrationPasswordError("Fuerte12345\\"))
        assertTrue(registrationPasswordError("Fuerte1234!").orEmpty().contains("12 caracteres"))
        assertTrue(registrationPasswordError("fuerte12345!").orEmpty().contains("mayúscula"))
        assertTrue(registrationPasswordError("FUERTE12345!").orEmpty().contains("minúscula"))
        assertTrue(registrationPasswordError("FuerteFuerte!").orEmpty().contains("número"))
        listOf(" ", "+", "😊").forEach { symbol ->
            assertTrue(registrationPasswordError("Fuerte12345$symbol").orEmpty().contains("carácter especial"))
        }
        assertNull(registrationPasswordError("Aa0!" + "a".repeat(4092)))
        assertTrue(registrationPasswordError("Aa0!" + "a".repeat(4093)).orEmpty().contains("4096"))
    }

    @Test fun privateRetrofitBindsTheUidAndNeverFollowsRedirects() = kotlinx.coroutines.runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { api ->
            okhttp3.mockwebserver.MockWebServer().use { other ->
                api.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(302)
                    .addHeader("Location", other.url("/forwarded")))
                var route: okhttp3.HttpUrl? = api.url("/")
                val projects = cl.duoc.deepsource.data.remote.NetworkClients.routed(auth, "uid", { route },
                    cl.duoc.deepsource.data.remote.Backend.PROJECTS)
                    .create(cl.duoc.deepsource.data.remote.ProjectsApi::class.java)
                assertTrue(runCatching { projects.list() }.exceptionOrNull() is IOException)
                assertEquals("Bearer token-for-uid", api.takeRequest().getHeader("Authorization"))
                assertEquals(0, other.requestCount)
                route = null
                assertTrue(runCatching { projects.list() }.exceptionOrNull() is IOException)
                assertEquals(1, auth.tokenRequests)
                route = other.url("/")
                other.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(404).setBody("proxy error"))
                assertTrue(runCatching { projects.list() }.exceptionOrNull() is IOException)
                assertEquals("Bearer token-for-uid", other.takeRequest().getHeader("Authorization"))
                other.enqueue(okhttp3.mockwebserver.MockResponse().setHeader("X-DeepSource-Service", "projects").setBody("[]"))
                assertTrue(projects.list().isEmpty())
                assertEquals("Bearer token-for-uid", other.takeRequest().getHeader("Authorization"))
                assertEquals(1, api.requestCount)
                auth.onToken = { route = api.url("/") }
                assertTrue(runCatching { projects.list() }.exceptionOrNull() is IOException)
                assertEquals(2, other.requestCount)
                assertEquals(1, api.requestCount)
            }
        }
    }

    @Test fun validatesLengthsAndDifferentiatesRoles() {
        val invalid = validateCatalogFields("", "", "x".repeat(4001), null)
        assertFalse(invalid.valid)
        assertNotNull(invalid.name)
        assertNotNull(invalid.client)
        assertNotNull(invalid.description)
        assertNotNull(invalid.hours)
        assertTrue(validateCatalogFields("Tarea", null, "", 1).valid)
        assertTrue(validateCatalogFields("Proyecto", "Cliente", "Detalle", 1).valid)
        assertFalse(validateCatalogFields("Proyecto", "Cliente", "", 100001).valid)
        assertTrue(UserRole.ADMIN.canManageTasks)
        assertTrue(UserRole.PROJECT_MANAGER.canManageTasks)
        assertFalse(UserRole.COLLABORATOR.canManageTasks)
        assertFalse(UserRole.SUPERVISOR.canRegisterTime)
    }

    private class FakeAuth : AuthRepository {
        override val session = MutableStateFlow<Session>(Session.SignedOut)
        var failure: Exception? = null
        var lastEmail: String? = null
        var name: String? = null
        var verifications = 0
        var tokenRequests = 0
        var onToken: () -> Unit = {}

        override suspend fun signIn(email: String, password: String) { lastEmail = email }
        override suspend fun register(name: String, email: String, password: String) {
            this.name = name
            session.value = Session.Unverified(email)
        }
        override suspend fun sendReset(email: String) { failure?.let { throw it } }
        override suspend fun sendVerification() { verifications++ }
        override suspend fun refresh() { session.value = Session.Verified(User("uid", "Cuenta", "persona@example.test")) }
        override suspend fun rename(name: String) = User("uid", name, "persona@example.test")
        override fun signOut() { session.value = Session.SignedOut }
        override fun token(uid: String): String {
            tokenRequests++
            onToken()
            return "token-for-$uid"
        }
    }
}
