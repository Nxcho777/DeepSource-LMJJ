package cl.duoc.deepsource.ui.screen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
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
import cl.duoc.deepsource.widget.useExpandedWidgetTimer
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.math.abs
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
        val recoveryLink = compose.onNodeWithText("Forgot password?", useUnmergedTree = true)
        recoveryLink.performScrollTo().assertIsDisplayed()
        screenshot("opciones-acceso")
        recoveryLink.assertTextFits()
        compose.onNode(hasText("Password") and !hasSetTextAction(), useUnmergedTree = true)
            .assertTextFits(singleLine = true)

        compose.onNodeWithText("Crear cuenta").performScrollTo().performClick()
        val name = compose.onNode(hasSetTextAction() and hasText("Nombre"))
        name.performScrollTo().performClick().assertIsFocused()
        name.performTextInput("Admin Demo")
        name.assertIsFocused()
        compose.onNode(hasSetTextAction() and hasText("Nombre") and hasText("Admin Demo")).assertExists()
        screenshot("registro-etiqueta-flotante")
        compose.onNodeWithText("Registrarme").performScrollTo().performClick()
        compose.onNodeWithText("Ingresa tu correo electrónico.", substring = true).assertExists()
        compose.onNodeWithText("Ingresa tu contraseña.", substring = true).assertExists()
        compose.onNodeWithText("Las contraseñas deben coincidir.", substring = true).assertExists()

        compose.onNodeWithText("Volver al inicio de sesión").performScrollTo()
            .assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Forgot password?").performScrollTo()
            .assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithText("Recuperar contraseña").performScrollTo().assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText("Correo electrónico")).assertExists()
        screenshot("recuperacion")

        compose.runOnIdle { auth.session.value = Session.Unverified("admin@example.test") }
        compose.onNodeWithText("Verifica tu correo").performScrollTo().assertIsDisplayed()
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
            compose.onNodeWithText(firstUser.name, useUnmergedTree = true).assertTextFits()
            for (label in listOf("Proyectos", "Registro")) {
                compose.onNodeWithText(label, useUnmergedTree = true).assertTextFits(singleLine = true)
            }
        } finally {
            database.close()
        }
    }

    @Test
    fun widgetRendersCompactAndSpaciousSizes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.runOnMainSync {
            val scale = context.resources.configuration.fontScale.coerceAtLeast(1f)
            // One UI entrega 428,57 × 241,14 dp para el widget de 4 × 2 celdas.
            val referenceWidth = 429
            val referenceHeight = maxOf(241, (223 + 120 * (scale - 1f)).roundToInt())
            for ((width, height, expanded) in listOf(
                Triple(140, 100, false),
                Triple(referenceWidth, referenceHeight, true),
                Triple((360 * scale).roundToInt(), (260 * scale).roundToInt(), true)
            )) {
                val reference = expanded && width == referenceWidth
                val name = "widget-${width}x$height"
                assertEquals(expanded, useExpandedWidgetTimer(context, width, height))
                val layout = if (expanded) R.layout.widget_deepsource_timer_expanded else R.layout.widget_deepsource_timer
                val views = RemoteViews(context.packageName, layout)
                styleWidgetTimer(context, views, width, height, R.drawable.ic_icono_1,
                    when {
                        reference -> "Portal Nova"
                        expanded -> "Proyecto con nombre\nsuficientemente largo"
                        else -> "Proyecto con nombre suficientemente largo"
                    },
                    "En progreso")
                views.setTextViewText(R.id.widget_task_name, "Trabajo general")
                views.setChronometer(R.id.widget_timer, SystemClock.elapsedRealtime() - 64_000L, null, false)
                views.setViewVisibility(R.id.widget_start, View.GONE)
                views.setViewVisibility(R.id.widget_timer_actions, View.VISIBLE)
                views.setViewVisibility(R.id.widget_timer_ring, View.VISIBLE)
                val widget = views.apply(context, FrameLayout(context))
                val density = context.resources.displayMetrics.density
                val widthPx = (width * density).roundToInt()
                val heightPx = (height * density).roundToInt()
                widget.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY))
                widget.layout(0, 0, widthPx, heightPx)
                fun bounds(view: View): Rect = Rect(0, 0, view.width, view.height).also {
                    (widget as ViewGroup).offsetDescendantRectToMyCoords(view, it)
                }
                val controls = listOf(R.id.widget_back, R.id.widget_task_select, R.id.widget_pause, R.id.widget_finish)
                for (id in controls) {
                    val control = widget.findViewById<View>(id)
                    // La tarjeta de tarea se usa como resumen cuando el reloj está en marcha.
                    val interactive = id != R.id.widget_task_select || expanded
                    if (interactive) assertTrue("Área táctil insuficiente en $name: $id",
                        control.height >= (48 * density).roundToInt() && control.width >= (48 * density).roundToInt())
                    assertTrue("Control recortado en $name: $id",
                        Rect(0, 0, widthPx, heightPx).contains(bounds(control)))
                }
                for (id in listOf(R.id.widget_timer, R.id.widget_timer_status, R.id.widget_task_name)) {
                    val textView = widget.findViewById<TextView>(id)
                    val lineLayout = checkNotNull(textView.layout)
                    assertTrue("${textView.text} se recorta en $name",
                        lineLayout.height <= textView.height - textView.totalPaddingTop - textView.totalPaddingBottom)
                }
                val titles = listOf(R.id.widget_selected_name, R.id.widget_selected_name_spacious)
                    .map { widget.findViewById<TextView>(it) }
                val title = titles.single { it.visibility == View.VISIBLE }
                assertEquals(View.VISIBLE, title.visibility)
                assertEquals(if (expanded) 2 else 1, title.maxLines)
                assertEquals(if (expanded && !reference) 2 else 1, title.lineCount)
                val textHeight = checkNotNull(title.layout).height
                val availableHeight = title.height - title.totalPaddingTop - title.totalPaddingBottom
                assertTrue("El nombre del proyecto se recorta en $name con fuente al ${scale * 100} % " +
                    "($textHeight px de texto en $availableHeight px disponibles)", textHeight <= availableHeight)
                if (expanded) {
                    val ring = widget.findViewById<ImageView>(R.id.widget_timer_ring_static)
                    val diameter = RectF(0f, 0f, ring.drawable.intrinsicWidth.toFloat(), ring.drawable.intrinsicHeight.toFloat())
                    ring.imageMatrix.mapRect(diameter)
                    val ringView = bounds(ring)
                    diameter.offset(ringView.left.toFloat(), ringView.top.toFloat())
                    assertEquals("Anillo circular en $name", diameter.width(), diameter.height(), density)
                    val spin = widget.findViewById<ProgressBar>(R.id.widget_timer_ring)
                    val spinBounds = bounds(spin)
                    val arc = spin.indeterminateDrawable.bounds
                    assertEquals("Arco circular en $name", diameter.width(), arc.width().toFloat(), density * 2)
                    assertEquals("Arco alineado con el anillo en $name", diameter.centerX(),
                        spinBounds.left + arc.exactCenterX(), density * 2)
                    assertEquals("Arco alineado con el anillo en $name", diameter.centerY(),
                        spinBounds.top + arc.exactCenterY(), density * 2)
                    assertTrue("Anillo pequeño en $name", diameter.width() >= minOf(widthPx * 0.33f, heightPx * 0.55f))
                    val clock = bounds(widget.findViewById(R.id.widget_timer))
                    val status = bounds(widget.findViewById(R.id.widget_timer_status))
                    assertEquals("Alineación del reloj en $name", diameter.centerX(), clock.exactCenterX(), density)
                    assertEquals("Alineación del estado en $name", diameter.centerX(), status.exactCenterX(), density)
                    assertEquals("Reloj y estado centrados en $name", diameter.centerY(),
                        (clock.top + status.bottom) / 2f, density * 2)
                    assertTrue("Proyecto a la derecha en $name", bounds(title).left > diameter.right)
                    val menu = bounds(widget.findViewById(R.id.widget_more))
                    val header = bounds(widget.findViewById(R.id.widget_header))
                    val divider = bounds(widget.findViewById(R.id.widget_header_divider))
                    val minimumTouch = (48 * density).roundToInt()
                    assertTrue(menu.width() >= minimumTouch && menu.height() >= minimumTouch)
                    assertEquals(header.top, menu.top)
                    assertTrue("Menú desalineado en $name", abs(header.right - menu.right) <= 1)
                    assertTrue(divider.height() > 0 && divider.top == header.bottom)
                    val task = bounds(widget.findViewById(R.id.widget_task_select))
                    val actions = bounds(widget.findViewById(R.id.widget_timer_actions))
                    assertTrue(task.left > diameter.right && task.bottom <= actions.top)
                    assertTrue(abs(task.width() - actions.width()) <= density)
                }
                val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                widget.draw(Canvas(bitmap))
                val taskLabel = widget.findViewById<TextView>(R.id.widget_task_name)
                val taskBounds = Rect(0, 0, taskLabel.width, taskLabel.height)
                (widget as ViewGroup).offsetDescendantRectToMyCoords(taskLabel, taskBounds)
                assertTrue("La tarea no se dibuja en $name", (taskBounds.top until taskBounds.bottom).any { y ->
                    (taskBounds.left until taskBounds.right).any { x ->
                        val pixel = bitmap.getPixel(x, y)
                        Color.red(pixel) > 140 && Color.green(pixel) > 160 && Color.blue(pixel) > 180
                    }
                })
                saveBitmap(name, bitmap)

                views.setViewVisibility(R.id.widget_timer_ring, View.GONE)
                views.setViewVisibility(R.id.widget_start, View.VISIBLE)
                views.setTextViewText(R.id.widget_task_name, "Seleccionar tarea")
                views.setTextViewText(R.id.widget_timer_status, "● LISTO")
                views.setChronometer(R.id.widget_timer, SystemClock.elapsedRealtime(), null, false)
                views.setViewVisibility(R.id.widget_timer_actions, View.GONE)
                val ready = views.apply(context, FrameLayout(context))
                ready.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY))
                ready.layout(0, 0, widthPx, heightPx)
                if (reference) {
                    val preview = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                    ready.draw(Canvas(preview))
                    saveBitmap("$name-listo", preview)
                }
                for (id in listOf(R.id.widget_start, R.id.widget_task_select)) {
                    val control = ready.findViewById<View>(id)
                    assertTrue("Área táctil insuficiente en estado listo de $name: $id",
                        control.height >= (48 * density).roundToInt() && control.width >= (48 * density).roundToInt())
                }
            }
        }
    }

    private fun SemanticsNodeInteraction.assertTextFits(singleLine: Boolean = false) {
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue(layouts.isNotEmpty())
        for (layout in layouts) {
            val paragraph = layout.multiParagraph
            assertTrue(
                "${layout.layoutInput.text}: ${layout.size}, ${paragraph.width} × ${paragraph.height}, ${layout.lineCount} líneas",
                paragraph.height <= layout.size.height + 1f &&
                    !paragraph.didExceedMaxLines &&
                    (!singleLine || layout.lineCount == 1) &&
                    (0 until layout.lineCount).none { line ->
                        layout.isLineEllipsized(line) || layout.getLineRight(line) - layout.getLineLeft(line) > layout.size.width + 1f
                    }
            )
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
