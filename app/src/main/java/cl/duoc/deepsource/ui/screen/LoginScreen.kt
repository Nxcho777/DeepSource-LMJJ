package cl.duoc.deepsource.ui.screen

import cl.duoc.deepsource.data.remote.validatedNetwork
import cl.duoc.deepsource.BuildConfig
import cl.duoc.deepsource.ui.theme.DeepSourceColor_0DFFFFFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_12FFFFFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_17FFFFFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_1A42C7B8
import cl.duoc.deepsource.ui.theme.DeepSourceColor_1AFFFFFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_1FFFFFFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_33FFFFFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_3DFFFFFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_402069A8
import cl.duoc.deepsource.ui.theme.DeepSourceColor_4520C5B2
import cl.duoc.deepsource.ui.theme.DeepSourceColor_4C5233C3
import cl.duoc.deepsource.ui.theme.DeepSourceColor_4D42C7B8
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF080D1C
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF2AAE9E
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF7D8AA7
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFAEB9D0
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFF7FAFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFFF6B6B

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cl.duoc.deepsource.ui.theme.DeepSourceInk
import cl.duoc.deepsource.ui.theme.DeepSourceTeal
import cl.duoc.deepsource.R
import cl.duoc.deepsource.ui.viewmodel.LoginViewModel
import cl.duoc.deepsource.ui.viewmodel.AuthForm
import cl.duoc.deepsource.ui.viewmodel.LoginUiState
import cl.duoc.deepsource.data.auth.Session

private val LoginSurface = DeepSourceColor_FF080D1C
private val LoginText = DeepSourceColor_FFF7FAFF
private val LoginMuted = DeepSourceColor_FFAEB9D0
private val LoginSubtle = DeepSourceColor_FF7D8AA7
private val LoginTeal = DeepSourceColor_FF2AAE9E
private val LoginError = DeepSourceColor_FFFF6B6B

@Composable
fun LoginScreen(viewModel: LoginViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val session by viewModel.session.collectAsStateWithLifecycle()

    Box(Modifier.fillMaxSize().background(LoginSurface)) {
        LoginAmbientBackground()
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    DeepSourceLogo()
                    Text(
                        "Control de proyectos y tiempo, en un solo lugar.",
                        color = LoginMuted,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(max = 290.dp)
                    )
                }
                Spacer(Modifier.height(36.dp))
                if (state.form == AuthForm.LOGIN && session == Session.SignedOut) {
                    LoginCard(
                        username = state.username,
                        usernameError = state.usernameError,
                        onUsernameChange = viewModel::setUsername,
                        password = state.password,
                        passwordError = state.passwordError,
                        onPasswordChange = viewModel::setPassword,
                        passwordVisible = state.passwordVisible,
                        onPasswordVisibilityChange = viewModel::togglePasswordVisibility,
                        rememberMe = state.rememberMe,
                        onRememberMeChange = viewModel::setRememberMe,
                        onGoogleHelp = viewModel::showGoogleHelp,
                        onPasswordHelp = { viewModel.showForm(AuthForm.RESET) },
                        onRegister = { viewModel.showForm(AuthForm.REGISTER) },
                        loginError = state.loginError,
                        message = state.message,
                        busy = state.busy,
                        onLogin = viewModel::submit
                    )
                } else {
                    AccountCard(state, session, viewModel)
                }
                Spacer(Modifier.height(26.dp))
                LoginSecurityFooter(session != Session.Unavailable && hasValidatedAuthNetwork())
            }
        }
    }
}

@Composable
private fun AccountCard(state: LoginUiState, session: Session, viewModel: LoginViewModel) {
    val pending = session as? Session.Unverified
    val unavailable = session == Session.Unavailable
    val title = when {
        pending != null -> "Verifica tu correo"
        unavailable -> "Autenticación no disponible"
        state.form == AuthForm.REGISTER -> "Crear cuenta"
        else -> "Recuperar contraseña"
    }
    val subtitle = when {
        pending != null -> "Abre el enlace enviado a ${pending.email} y vuelve a DeepSource."
        unavailable -> "Comprueba la conexión y vuelve a intentar."
        state.form == AuthForm.REGISTER -> "Crea tu cuenta para acceder a tu espacio de trabajo."
        else -> "Enviaremos un enlace a tu correo electrónico."
    }
    AuthCard(title, subtitle, icon = {
        if (state.form == AuthForm.REGISTER && pending == null && !unavailable) UserGlyph(27.dp)
        else LockGlyph(27.dp)
    }) {
        when {
            pending != null -> {
                AccountAction("Ya verifiqué mi correo", state.busy, viewModel::checkVerification)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AccountLink("Reenviar enlace", state.busy, viewModel::resendVerification)
                    AccountLink("Cerrar sesión", state.busy, viewModel::signOut)
                }
            }
            unavailable -> {
                AccountAction("Reintentar", state.busy, viewModel::checkVerification)
                AccountLink("Volver al inicio", state.busy, viewModel::signOut)
            }
            else -> {
                Column(verticalArrangement = Arrangement.spacedBy(17.dp)) {
                    if (state.form == AuthForm.REGISTER) {
                        LoginField("Nombre", state.name, viewModel::setName, LoginFieldKind.Text, errorMessage = state.nameError)
                    }
                    LoginField("Correo electrónico", state.username, viewModel::setUsername, LoginFieldKind.User, errorMessage = state.usernameError)
                    if (state.form == AuthForm.REGISTER) {
                        LoginField("Contraseña", state.password, viewModel::setPassword, LoginFieldKind.Password,
                            state.passwordVisible, viewModel::togglePasswordVisibility, state.passwordError)
                        LoginField("Confirmar contraseña", state.confirmation, viewModel::setConfirmation, LoginFieldKind.Password,
                            state.passwordVisible, viewModel::togglePasswordVisibility, state.confirmationError)
                    }
                }
                AccountAction(if (state.form == AuthForm.REGISTER) "Registrarme" else "Enviar enlace", state.busy, viewModel::submit)
                AccountLink("Volver al inicio de sesión", state.busy) { viewModel.showForm(AuthForm.LOGIN) }
            }
        }
        AuthFeedback(state.message, state.loginError)
    }
}

@Composable
private fun AccountAction(label: String, busy: Boolean, onClick: () -> Unit, busyLabel: String = "Espera un momento…") {
    Button(
        onClick = onClick, enabled = !busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = DeepSourceTeal, contentColor = DeepSourceInk),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 24.dp, vertical = 8.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (busy) busyLabel else label, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                textAlign = TextAlign.Center)
            ArrowGlyph()
        }
    }
}

@Composable
private fun AccountLink(label: String, busy: Boolean, onClick: () -> Unit) {
    Text(label, color = LoginMuted, fontSize = 12.sp, textDecoration = TextDecoration.Underline,
        modifier = Modifier.clickable(enabled = !busy, onClick = onClick))
}

@Composable
private fun LoginAmbientBackground() {
    Canvas(Modifier.fillMaxSize()) {
        drawCircle(
            brush = Brush.radialGradient(listOf(DeepSourceColor_4520C5B2, Color.Transparent), Offset(size.width * .72f, -size.height * .05f), size.width * .98f),
            radius = size.width * .98f,
            center = Offset(size.width * .72f, -size.height * .05f)
        )
        drawCircle(
            brush = Brush.radialGradient(listOf(DeepSourceColor_4C5233C3, Color.Transparent), Offset(-size.width * .20f, size.height * .57f), size.width),
            radius = size.width,
            center = Offset(-size.width * .20f, size.height * .57f)
        )
        drawCircle(
            brush = Brush.radialGradient(listOf(DeepSourceColor_402069A8, Color.Transparent), Offset(size.width * .95f, size.height * .90f), size.width * .82f),
            radius = size.width * .82f,
            center = Offset(size.width * .95f, size.height * .90f)
        )
    }
}

@Composable
private fun DeepSourceLogo() {
    androidx.compose.foundation.Image(
        painter = painterResource(R.drawable.deepsource_logo),
        contentDescription = "Deep Source",
        modifier = Modifier.width(144.dp).height(44.dp),
        contentScale = ContentScale.Fit
    )
}

@Composable
private fun LoginCard(
    username: String,
    usernameError: String?,
    onUsernameChange: (String) -> Unit,
    password: String,
    passwordError: String?,
    onPasswordChange: (String) -> Unit,
    passwordVisible: Boolean,
    onPasswordVisibilityChange: () -> Unit,
    rememberMe: Boolean,
    onGoogleHelp: () -> Unit,
    onPasswordHelp: () -> Unit,
    onRememberMeChange: (Boolean) -> Unit,
    loginError: String?,
    message: String?,
    busy: Boolean,
    onRegister: () -> Unit,
    onLogin: () -> Unit
) {
    val passwordLabel = "Password"
    val textStyle = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)
    val textMeasurer = rememberTextMeasurer()
    val labelWidth = with(LocalDensity.current) {
        textMeasurer.measure(passwordLabel, style = textStyle).size.width.toDp()
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // El campo reserva 48 dp por icono y 16 dp de relleno por lado.
        val cardPadding = ((maxWidth - labelWidth - 128.dp) / 2).coerceIn(8.dp, 20.dp)
        AuthCard("Sign In", "Accede a tu espacio de trabajo", icon = { UserGlyph(27.dp) }, horizontalPadding = cardPadding) {
            Column(verticalArrangement = Arrangement.spacedBy(17.dp)) {
                LoginField("Username", username, onUsernameChange, LoginFieldKind.User, errorMessage = usernameError)
                LoginField(
                    passwordLabel,
                    password,
                    onPasswordChange,
                    LoginFieldKind.Password,
                    passwordVisible,
                    onPasswordVisibilityChange,
                    errorMessage = passwordError
                )
            }
            LoginOptions(rememberMe, onRememberMeChange, onGoogleHelp, onPasswordHelp)
            AccountAction("LOGIN", busy, onLogin, busyLabel = "LOGIN")
            Text("Crear cuenta", color = LoginTeal, modifier = Modifier.clickable(enabled = !busy, onClick = onRegister))
            AuthFeedback(message, loginError)
        }
    }
}

@Composable
private fun AuthCard(
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp = 20.dp,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(DeepSourceColor_1AFFFFFF, DeepSourceColor_0DFFFFFF)), shape)
            .border(1.dp, DeepSourceColor_33FFFFFF, shape)
            .padding(horizontal = horizontalPadding, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(52.dp).background(DeepSourceColor_1A42C7B8, CircleShape).border(1.dp, DeepSourceColor_4D42C7B8, CircleShape),
                contentAlignment = Alignment.Center
            ) { icon() }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = LoginText, fontSize = 27.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = LoginMuted, fontSize = 12.sp, lineHeight = 17.sp)
            }
        }
        content()
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun LoginOptions(
    rememberMe: Boolean,
    onRememberMeChange: (Boolean) -> Unit,
    onGoogleHelp: () -> Unit,
    onPasswordHelp: () -> Unit
) {
    OutlinedButton(
        onClick = onGoogleHelp,
        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, DeepSourceColor_33FFFFFF),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = DeepSourceColor_12FFFFFF,
            contentColor = LoginText
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(R.drawable.ic_google),
                contentDescription = null,
                modifier = Modifier.size(44.dp),
                contentScale = ContentScale.Fit
            )
            Text(
                "Iniciar sesión con Google",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center
            )
        }
    }
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.align(Alignment.CenterVertically)
                .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) { onRememberMeChange(!rememberMe) },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RememberCheckbox(rememberMe)
            Text("Recordar correo", color = LoginMuted, fontSize = 12.sp)
        }
        Text(
            "Forgot password?",
            color = LoginMuted,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            textDecoration = TextDecoration.Underline,
            modifier = Modifier.align(Alignment.CenterVertically).clickable(onClick = onPasswordHelp)
        )
    }
}

@Composable
private fun AuthFeedback(message: String?, error: String?) {
    message?.let { Text(it, color = LoginMuted, fontSize = 12.sp) }
    error?.let { Text(it, color = LoginError, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
}

@Composable
private fun hasValidatedAuthNetwork(): Boolean {
    if (BuildConfig.AUTH_EMULATOR_HOST.isNotBlank() || BuildConfig.AUTH_PROJECT.isBlank() ||
        BuildConfig.AUTH_API_KEY.isBlank()) return false
    val context = LocalContext.current.applicationContext
    val validated by remember(context) { validatedNetwork(context) }.collectAsStateWithLifecycle(false)
    return validated
}

@Composable
private fun LoginSecurityFooter(secureConnection: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(6.dp).background(LoginTeal, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(
            if (secureConnection) "Conexión segura · Deep Source Workspace" else "Deep Source Workspace",
            color = LoginSubtle,
            fontSize = 11.sp,
            textAlign = TextAlign.Center
        )
    }
}

private enum class LoginFieldKind { User, Password, Text }

@Composable
private fun LoginField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    kind: LoginFieldKind,
    passwordVisible: Boolean = false,
    onPasswordVisibilityChange: (() -> Unit)? = null,
    errorMessage: String? = null
) {
    val passwordField = kind == LoginFieldKind.Password
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label, fontWeight = FontWeight.SemiBold) },
        singleLine = true,
        textStyle = TextStyle(fontSize = 15.sp),
        shape = RoundedCornerShape(14.dp),
        isError = errorMessage != null,
        supportingText = errorMessage?.let { { Text("⚠  $it", fontSize = 12.sp) } },
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = LoginText, unfocusedTextColor = LoginText, errorTextColor = LoginText,
            focusedContainerColor = DeepSourceColor_17FFFFFF, unfocusedContainerColor = DeepSourceColor_17FFFFFF,
            errorContainerColor = DeepSourceColor_17FFFFFF,
            focusedBorderColor = LoginTeal, unfocusedBorderColor = DeepSourceColor_33FFFFFF,
            focusedLabelColor = LoginTeal, unfocusedLabelColor = LoginMuted,
            cursorColor = LoginText, errorCursorColor = LoginError,
            errorBorderColor = LoginError, errorLabelColor = LoginError, errorSupportingTextColor = LoginError
        ),
        keyboardOptions = KeyboardOptions(
            keyboardType = when (kind) {
                LoginFieldKind.User -> KeyboardType.Email
                LoginFieldKind.Password -> KeyboardType.Password
                LoginFieldKind.Text -> KeyboardType.Text
            }
        ),
        visualTransformation = if (passwordField && !passwordVisible) PasswordVisualTransformation() else VisualTransformation.None,
        leadingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(start = 16.dp)) {
                if (passwordField) LockGlyph() else UserGlyph(18.dp)
                Box(Modifier.width(1.dp).height(20.dp).background(DeepSourceColor_3DFFFFFF))
            }
        },
        trailingIcon = onPasswordVisibilityChange?.let { toggle ->
            {
                val action = if (passwordVisible) "Ocultar" else "Mostrar"
                Box(
                    Modifier.size(48.dp).clickable(onClick = toggle)
                        .semantics { contentDescription = "$action $label" },
                    contentAlignment = Alignment.Center
                ) { EyeGlyph(passwordVisible) }
            }
        }
    )
}

@Composable
private fun RememberCheckbox(checked: Boolean) {
    Box(
        Modifier.size(18.dp).clip(RoundedCornerShape(4.dp)).background(DeepSourceColor_1FFFFFFF).border(1.dp, DeepSourceColor_3DFFFFFF, RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center
    ) { if (checked) CheckGlyph() }
}

@Composable
private fun UserGlyph(glyphSize: androidx.compose.ui.unit.Dp) {
    Canvas(Modifier.size(glyphSize)) {
        val stroke = 1.8.dp.toPx()
        drawCircle(LoginMuted, size.minDimension * .19f, Offset(size.width / 2, size.height * .31f), style = Stroke(stroke))
        drawArc(LoginMuted, 204f, 132f, false, Offset(size.width * .17f, size.height * .43f), androidx.compose.ui.geometry.Size(size.width * .66f, size.height * .48f), style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

@Composable
private fun LockGlyph(glyphSize: androidx.compose.ui.unit.Dp = 18.dp) {
    Canvas(Modifier.size(glyphSize)) {
        val stroke = 1.8.dp.toPx()
        drawRoundRect(LoginMuted, Offset(size.width * .20f, size.height * .45f), androidx.compose.ui.geometry.Size(size.width * .60f, size.height * .40f), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()), style = Stroke(stroke))
        drawArc(LoginMuted, 180f, 180f, false, Offset(size.width * .31f, size.height * .12f), androidx.compose.ui.geometry.Size(size.width * .38f, size.height * .52f), style = Stroke(stroke))
    }
}

@Composable
private fun EyeGlyph(visible: Boolean) {
    Canvas(Modifier.size(18.dp)) {
        val stroke = 1.7.dp.toPx()
        drawOval(LoginMuted, Offset(size.width * .10f, size.height * .25f), androidx.compose.ui.geometry.Size(size.width * .80f, size.height * .50f), style = Stroke(stroke))
        drawCircle(LoginMuted, size.minDimension * .12f, Offset(size.width / 2, size.height / 2))
        if (!visible) drawLine(LoginMuted, Offset(size.width * .14f, size.height * .14f), Offset(size.width * .86f, size.height * .86f), stroke, StrokeCap.Round)
    }
}

@Composable
private fun CheckGlyph() {
    Canvas(Modifier.size(12.dp)) {
        drawLine(Color.White, Offset(size.width * .18f, size.height * .52f), Offset(size.width * .42f, size.height * .74f), 1.7.dp.toPx(), StrokeCap.Round)
        drawLine(Color.White, Offset(size.width * .42f, size.height * .74f), Offset(size.width * .82f, size.height * .25f), 1.7.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
private fun ArrowGlyph() {
    val tint = LocalContentColor.current
    Canvas(Modifier.size(18.dp)) {
        val stroke = 1.8.dp.toPx()
        drawLine(tint, Offset(size.width * .15f, size.height / 2), Offset(size.width * .83f, size.height / 2), stroke, StrokeCap.Round)
        drawLine(tint, Offset(size.width * .58f, size.height * .24f), Offset(size.width * .83f, size.height / 2), stroke, StrokeCap.Round)
        drawLine(tint, Offset(size.width * .83f, size.height / 2), Offset(size.width * .58f, size.height * .76f), stroke, StrokeCap.Round)
    }
}
