package cl.duoc.deepsource.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cl.duoc.deepsource.data.auth.AuthRepository
import cl.duoc.deepsource.domain.model.registrationPasswordError
import com.google.firebase.auth.FirebaseAuthException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AuthForm { LOGIN, REGISTER, RESET }

data class LoginUiState(
    val form: AuthForm = AuthForm.LOGIN,
    val username: String = "",
    val password: String = "",
    val confirmation: String = "",
    val name: String = "",
    val passwordVisible: Boolean = false,
    val rememberMe: Boolean = false,
    val usernameError: String? = null,
    val passwordError: String? = null,
    val confirmationError: String? = null,
    val nameError: String? = null,
    val loginError: String? = null,
    val message: String? = null,
    val busy: Boolean = false
)

class LoginViewModel(private val savedState: SavedStateHandle, private val auth: AuthRepository) : ViewModel() {
    companion object {
        fun factory(auth: AuthRepository) = viewModelFactory {
            initializer { LoginViewModel(createSavedStateHandle(), auth) }
        }
    }

    private val state = MutableStateFlow(LoginUiState(
        username = savedState["email"] ?: "", rememberMe = savedState["rememberEmail"] ?: false
    ))
    val uiState = state.asStateFlow()
    val session = auth.session

    fun setUsername(value: String) = state.update { it.copy(username = value, usernameError = null, loginError = null) }
    fun setPassword(value: String) = state.update { it.copy(password = value, passwordError = null, loginError = null) }
    fun setConfirmation(value: String) = state.update { it.copy(confirmation = value, confirmationError = null) }
    fun setName(value: String) = state.update { it.copy(name = value, nameError = null) }
    fun togglePasswordVisibility() = state.update { it.copy(passwordVisible = !it.passwordVisible) }
    fun setRememberMe(value: Boolean) = state.update { it.copy(rememberMe = value) }
    fun showGoogleHelp() = state.update { it.copy(message = "Ingresa con el correo y contraseña de tu cuenta DeepSource.") }

    fun showForm(form: AuthForm) {
        if (state.value.busy) return
        state.update { LoginUiState(form = form, username = it.username, rememberMe = it.rememberMe) }
    }

    fun submit() {
        val form = state.value
        if (form.busy) return
        val validated = validateAuthForm(form)
        state.value = validated
        if (listOf(validated.usernameError, validated.passwordError, validated.confirmationError, validated.nameError).any { it != null }) return
        val email = form.username.trim()
        savedState["rememberEmail"] = form.rememberMe
        savedState["email"] = email.takeIf { form.rememberMe }
        execute {
            when (form.form) {
                AuthForm.LOGIN -> auth.signIn(email, form.password)
                AuthForm.REGISTER -> auth.register(form.name.trim(), email, form.password)
                AuthForm.RESET -> {
                    try {
                        auth.sendReset(email)
                    } catch (error: FirebaseAuthException) {
                        if (error.errorCode != "ERROR_USER_NOT_FOUND") throw error
                    }
                    state.update { it.copy(message = "Si el correo tiene una cuenta, recibirá un enlace para restablecer la contraseña.") }
                }
            }
            state.update { it.copy(password = "", confirmation = "", passwordVisible = false) }
        }
    }

    fun checkVerification() = execute { auth.refresh() }
    fun resendVerification() = execute {
        auth.sendVerification()
        state.update { it.copy(message = "Enviamos un enlace de verificación. Revisa tu correo.") }
    }

    fun signOut() {
        auth.signOut()
        state.value = LoginUiState(username = savedState["email"] ?: "", rememberMe = savedState["rememberEmail"] ?: false)
    }

    private fun execute(operation: suspend () -> Unit) {
        if (state.value.busy) return
        state.update { it.copy(busy = true, loginError = null, message = null) }
        viewModelScope.launch {
            try {
                operation()
            } catch (error: CancellationException) {
                throw error
            } catch (error: FirebaseAuthException) {
                val passwordRejected = error.errorCode in setOf("ERROR_WEAK_PASSWORD", "ERROR_PASSWORD_DOES_NOT_MEET_REQUIREMENTS")
                val message = when (error.errorCode) {
                    "ERROR_TOO_MANY_REQUESTS" -> "Espera un momento antes de volver a intentarlo."
                    "ERROR_WEAK_PASSWORD", "ERROR_PASSWORD_DOES_NOT_MEET_REQUIREMENTS" -> "La contraseña no cumple la política de seguridad."
                    "ERROR_EMAIL_ALREADY_IN_USE" -> "No se pudo registrar la cuenta. Puedes iniciar sesión o recuperar tu contraseña."
                    else -> "No se pudo completar la operación. Revisa los datos o vuelve a intentarlo."
                }
                state.update { if (passwordRejected) it.copy(passwordError = message)
                    else it.copy(loginError = message) }
            } catch (_: Exception) {
                state.update { it.copy(loginError = "No se pudo conectar con el servicio de autenticación.") }
            } finally {
                state.update { it.copy(busy = false) }
            }
        }
    }
}

internal fun validateAuthForm(state: LoginUiState): LoginUiState = state.copy(
    usernameError = when {
        state.username.isBlank() -> "Ingresa tu correo electrónico."
        !state.username.trim().matches(Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) || state.username.trim().length > 254 ->
            "Ingresa un correo electrónico válido."
        else -> null
    },
    passwordError = when {
        state.form == AuthForm.RESET -> null
        state.password.isBlank() -> "Ingresa tu contraseña."
        state.form == AuthForm.REGISTER -> registrationPasswordError(state.password)
        else -> null
    },
    nameError = if (state.form == AuthForm.REGISTER) cl.duoc.deepsource.domain.model.profileNameError(state.name) else null,
    confirmationError = if (state.form == AuthForm.REGISTER && (state.confirmation.isEmpty() || state.confirmation != state.password))
        "Las contraseñas deben coincidir." else null,
    loginError = null
)
