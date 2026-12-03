package cl.duoc.deepsource.ui.viewmodel

import cl.duoc.deepsource.data.remote.SupabaseAuthSession
import android.util.Patterns
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cl.duoc.deepsource.BuildConfig
import cl.duoc.deepsource.data.remote.SupabaseAuth
import cl.duoc.deepsource.data.remote.SupabaseSessionStore
import android.content.Context
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException

data class LoginUiState(
    val username: String = "marina.soto@deepsource.cl",
    val password: String = "deepsource",
    val passwordVisible: Boolean = false,
    val rememberMe: Boolean = true,
    val usernameError: String? = null,
    val passwordError: String? = null,
    val loginError: String? = null,
    val loginMessage: String? = null,
    val session: SupabaseAuthSession? = null,
    val isSigningIn: Boolean = false,
    val isRestoringSession: Boolean = false
)

class LoginViewModel(private val savedStateHandle: SavedStateHandle, private val context: Context) : ViewModel() {
    companion object {
        val Factory = viewModelFactory {
            initializer {
                LoginViewModel(createSavedStateHandle(), this[androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]!!)
            }
        }
    }

    private val authEnabled = BuildConfig.SUPABASE_AUTH_URL.isNotBlank()

    private val _uiState = MutableStateFlow(
        LoginUiState(
            username = savedStateHandle.get<String>("username")
                ?: if (authEnabled) "" else "marina.soto@deepsource.cl",
            password = if (authEnabled) "" else savedStateHandle["password"] ?: "deepsource",
            rememberMe = savedStateHandle["rememberMe"] ?: true
        )
    )
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    init {
        if (authEnabled) restoreSession()
    }

    private fun restoreSession() {
        val token = SupabaseSessionStore.load(context) ?: return
        _uiState.update { it.copy(isRestoringSession = true) }
        viewModelScope.launch {
            try {
                val session = SupabaseAuth.refresh(token)
                SupabaseSessionStore.save(context, session.refreshToken)
                _uiState.update { it.copy(session = session) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: HttpException) {
                // Only discard the saved session if Supabase rejects the refresh token.
                if (error.code() == 400 || error.code() == 401) SupabaseSessionStore.clear(context)
            } catch (_: Exception) {
                // Network failures should not destroy the saved login.
            } finally {
                _uiState.update { it.copy(isRestoringSession = false) }
            }
        }
    }

    fun setUsername(value: String) {
        savedStateHandle["username"] = value
        _uiState.update {
            it.copy(username = value, usernameError = null, loginError = null, loginMessage = null)
        }
    }

    fun setPassword(value: String) {
        if (!authEnabled) {
            savedStateHandle["password"] = value
        }
        _uiState.update {
            it.copy(password = value, passwordError = null, loginError = null, loginMessage = null)
        }
    }

    fun togglePasswordVisibility() {
        _uiState.update { it.copy(passwordVisible = !it.passwordVisible) }
    }

    fun setRememberMe(value: Boolean) {
        savedStateHandle["rememberMe"] = value
        _uiState.update { it.copy(rememberMe = value) }
    }

    fun loginEmail(): String = _uiState.value.username.trim()

    fun showGoogleHelp() = _uiState.update {
        it.copy(loginError = "Ingresa con tu correo y contraseña.", loginMessage = null)
    }

    fun showPasswordHelp() = _uiState.update {
        it.copy(
            loginError = "Solicita las credenciales de evaluación al equipo de DeepSource.",
            loginMessage = null
        )
    }

    fun submitLogin(onDemoLogin: () -> Unit) {
        if (!authEnabled) {
            if (validateLogin()) onDemoLogin()
            return
        }

        val state = _uiState.value
        if (state.isSigningIn) return

        val email = state.username.trim()
        if (!validateFields(email, state.password)) return

        _uiState.update { it.copy(isSigningIn = true) }

        viewModelScope.launch {
            try {
                val session = SupabaseAuth.signIn(email, state.password)
                if (state.rememberMe) SupabaseSessionStore.save(context, session.refreshToken)
                else SupabaseSessionStore.clear(context)
                _uiState.update {
                    it.copy(password = "", session = session)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: HttpException) {
                val message = if (error.code() == 400 || error.code() == 401) {
                    "Revisa el correo y la contraseña de la cuenta de prueba."
                } else {
                    "Supabase Auth devolvió un error HTTP ${error.code()}."
                }
                _uiState.update { it.copy(loginError = message) }
            } catch (_: IOException) {
                _uiState.update {
                    it.copy(loginError = "No se pudo conectar con Supabase Auth.")
                }
            } catch (error: IllegalStateException) {
                _uiState.update { it.copy(loginError = error.message) }
            } finally {
                _uiState.update { it.copy(isSigningIn = false) }
            }
        }
    }

    fun validateLogin(): Boolean {
        val email = loginEmail()
        val password = _uiState.value.password
        if (!validateFields(email, password)) return false

        val valid = when {
            email.equals("marina.soto@deepsource.cl", ignoreCase = true) -> password == "deepsource"
            email.equals("admin@deepsource.cl", ignoreCase = true) -> password == "deepsource-admin"
            else -> false
        }
        if (!valid) {
            _uiState.update { it.copy(loginError = "Correo o contraseña incorrectos.") }
        }
        return valid
    }

    private fun validateFields(email: String, password: String): Boolean {
        val usernameError = when {
            email.isBlank() -> "Ingresa tu correo electrónico."
            !Patterns.EMAIL_ADDRESS.matcher(email).matches() -> "Ingresa un correo electrónico válido."
            else -> null
        }
        val passwordError = if (password.isBlank()) "Ingresa tu contraseña." else null

        _uiState.update {
            it.copy(
                usernameError = usernameError,
                passwordError = passwordError,
                loginError = null,
                loginMessage = null
            )
        }
        return usernameError == null && passwordError == null
    }
    fun signOut() {
        SupabaseSessionStore.clear(context)
        _uiState.update {
            it.copy(session = null, password = "", loginError = null, loginMessage = null)
        }
    }
}