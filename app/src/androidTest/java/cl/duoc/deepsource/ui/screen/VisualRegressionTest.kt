package cl.duoc.deepsource.ui.screen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cl.duoc.deepsource.R
import cl.duoc.deepsource.data.auth.AuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.repository.testRepository
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.navigation.AppDestination
import cl.duoc.deepsource.notification.TimeEntryNotifier
import cl.duoc.deepsource.ui.DeepSourceContent
import cl.duoc.deepsource.ui.theme.DeepSourceTheme
import cl.duoc.deepsource.ui.viewmodel.LoginViewModel
import cl.duoc.deepsource.ui.viewmodel.WorkspaceViewModel
import cl.duoc.deepsource.widget.styleWidgetTimer
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.math.roundToInt

class VisualRegressionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun splashKeepsTheDeepSourceBranding() {
        compose.mainClock.autoAdvance = false
        compose.setContent { DeepSourceTheme { SplashScreen(onSplashFinished = {}) } }
        compose.mainClock.advanceTimeBy(1_250)
        compose.onNodeWithContentDescription("Logo DeepSource").assertIsDisplayed()
        compose.onNodeWithContentDescription("DeepSource").assertIsDisplayed()
        screenshot("splash")
    }

    @Test
    fun authVariantsKeepFieldLabelsAndErrors() {
        val auth = FixtureAuth()
        val viewModel = LoginViewModel(SavedStateHandle(), auth)
        compose.setContent { DeepSourceTheme { LoginScreen(viewModel) } }
        compose.onNodeWithText("Sign In").assertIsDisplayed()
        compose.onNodeWithText("Conexión segura", substring = true).assertDoesNotExist()
        screenshot("login")

        compose.onNodeWithText("Crear cuenta").performScrollTo().performClick()
        val name = compose.onNode(hasSetTextAction() and hasText("Nombre"))
        name.performClick().assertIsFocused()
        name.performTextInput("Admin Demo")
        name.assertIsFocused()
        compose.onNode(hasSetTextAction() and hasText("Nombre") and hasText("Admin Demo")).assertExists()
        screenshot("registro-etiqueta-flotante")
        compose.onNodeWithText("Registrarme").performScrollTo().performClick()
        compose.onNodeWithText("Ingresa tu correo electrónico.", substring = true).assertExists()
        compose.onNodeWithText("Ingresa tu contraseña.", substring = true).assertExists()
        compose.onNodeWithText("Las contraseñas deben coincidir.", substring = true).assertExists()

        compose.onNodeWithText("Volver al inicio de sesión").performScrollTo().performClick()
        compose.onNodeWithText("Forgot password?").performScrollTo().performClick()
        compose.onNodeWithText("Recuperar contraseña").assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Correo electrónico")).assertExists()
        screenshot("recuperacion")

        compose.runOnIdle { auth.session.value = Session.Unverified("admin@example.test") }
        compose.onNodeWithText("Verifica tu correo").assertIsDisplayed()
        compose.onNodeWithText("Ya verifiqué mi correo").assertExists()
        screenshot("verificacion")
    }

    @Test
    fun authenticatedNavigationShowsCurrentInitialsAndRestoresAurora() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, DeepSourceDatabase::class.java).build()
        val auth = FixtureAuth()
        val firstUser = User("user-1", "Admin Demo", "admin@example.test")
        try {
            val repository = testRepository(database)
            runBlocking { repository.seedIfNeeded(); repository.setAccount(firstUser) }
            val workspace = WorkspaceViewModel(repository, SavedStateHandle(), {},
                TimeEntryNotifier { _, _ -> false }, context, account = firstUser)
            auth.session.value = Session.Verified(firstUser)
            compose.mainClock.autoAdvance = false
            compose.setContent {
                DeepSourceTheme {
                    DeepSourceContent(auth, AppDestination.Projects.route, null,
                        workspaceFactory = { viewModelFactory { initializer { workspace } } })
                }
            }
            compose.mainClock.advanceTimeBy(300)
            compose.waitUntil(5_000) { workspace.uiState.value.currentUser?.name == firstUser.name }
            compose.mainClock.advanceTimeBy(300)
            compose.onNodeWithText("AD").assertIsDisplayed()
            compose.onNodeWithText("MS").assertDoesNotExist()
            screenshot("proyectos-aurora-a")
            compose.mainClock.advanceTimeBy(2_500)
            screenshot("proyectos-aurora-b")

            compose.onNodeWithText("Perfil", substring = false).performClick()
            compose.mainClock.advanceTimeBy(800)
            compose.onNodeWithText("AD").assertIsDisplayed()
            screenshot("perfil")
        } finally {
            database.close()
        }
    }

    @Test
    fun widgetRendersCompactAndSpaciousSizes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.runOnMainSync {
            for ((name, width, height) in listOf(Triple("widget-compacto", 210, 195), Triple("widget-amplio", 280, 240))) {
                val views = RemoteViews(context.packageName, R.layout.widget_deepsource_timer)
                styleWidgetTimer(context, views, width, height, R.drawable.ic_icono_1,
                    "Proyecto con nombre suficientemente largo", "En progreso")
                views.setTextViewText(R.id.widget_task_select, "Tarea: Trabajo general  ›")
                views.setChronometer(R.id.widget_timer, SystemClock.elapsedRealtime() - 64_000L, null, false)
                views.setViewVisibility(R.id.widget_start, View.GONE)
                views.setViewVisibility(R.id.widget_timer_actions, View.VISIBLE)
                val widget = views.apply(context, FrameLayout(context))
                val density = context.resources.displayMetrics.density
                val widthPx = (width * density).roundToInt()
                val heightPx = (height * density).roundToInt()
                widget.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY))
                widget.layout(0, 0, widthPx, heightPx)
                for (id in listOf(R.id.widget_timer, R.id.widget_timer_status, R.id.widget_task_select)) {
                    val textView = widget.findViewById<TextView>(id)
                    val lineLayout = checkNotNull(textView.layout)
                    assertTrue("${textView.text} se recorta en $name",
                        lineLayout.height <= textView.height - textView.totalPaddingTop - textView.totalPaddingBottom)
                }
                val spacious = name == "widget-amplio"
                val title = widget.findViewById<TextView>(if (spacious) R.id.widget_selected_name_spacious else R.id.widget_selected_name)
                assertEquals(if (spacious) 2 else 1, title.lineCount)
                val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                widget.draw(Canvas(bitmap))
                val taskLabel = widget.findViewById<TextView>(R.id.widget_task_select)
                val taskBounds = Rect(0, 0, taskLabel.width, taskLabel.height)
                (widget as ViewGroup).offsetDescendantRectToMyCoords(taskLabel, taskBounds)
                assertTrue("La tarea no se dibuja en $name", (taskBounds.top until taskBounds.bottom).any { y ->
                    (taskBounds.left until taskBounds.right).any { x ->
                        val pixel = bitmap.getPixel(x, y)
                        Color.red(pixel) > 140 && Color.green(pixel) > 160 && Color.blue(pixel) > 180
                    }
                })
                saveBitmap(name, bitmap)
            }
        }
    }

    private fun screenshot(name: String) {
        saveBitmap(name, compose.onRoot().captureToImage().asAndroidBitmap())
    }

    private fun saveBitmap(name: String, bitmap: Bitmap) {
        try {
            val output = InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("visual-regression") ?: return
            File(output, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
    }

    private class FixtureAuth : AuthRepository {
        override val session = MutableStateFlow<Session>(Session.SignedOut)
        override suspend fun signIn(email: String, password: String) = Unit
        override suspend fun register(name: String, email: String, password: String) = Unit
        override suspend fun sendReset(email: String) = Unit
        override suspend fun sendVerification() = Unit
        override suspend fun refresh() = Unit
        override suspend fun rename(name: String): User = error("Unused")
        override fun signOut() { session.value = Session.SignedOut }
        override fun token(uid: String): String = error("Unused")
    }
}
