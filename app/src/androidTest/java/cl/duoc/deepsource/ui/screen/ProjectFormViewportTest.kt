package cl.duoc.deepsource.ui.screen

import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.repository.testRepository
import cl.duoc.deepsource.navigation.AppDestination
import cl.duoc.deepsource.navigation.DeepSourceAuthenticatedContent
import cl.duoc.deepsource.notification.TimeEntryNotifier
import cl.duoc.deepsource.ui.component.DialogBackdropHost
import cl.duoc.deepsource.ui.theme.DeepSourceTheme
import cl.duoc.deepsource.ui.viewmodel.WorkspaceViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProjectFormViewportTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun projectFieldsAndActionsRemainReachableWithMultipleTasks() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, DeepSourceDatabase::class.java).build()
        try {
            val workspace = WorkspaceViewModel(
                testRepository(database),
                SavedStateHandle(mapOf("currentUserId" to "user-admin", "userId" to "user-admin")),
                {}, TimeEntryNotifier { _, _ -> false }, context
            )
            compose.activityRule.scenario.onActivity { it.enableEdgeToEdge() }
            compose.setContent {
                DeepSourceTheme {
                    DialogBackdropHost(Modifier.fillMaxSize()) {
                        DeepSourceAuthenticatedContent(workspace, AppDestination.Projects.route, null, {})
                    }
                }
            }
            compose.waitUntil(5_000) { workspace.uiState.value.isAdmin }
            val tabBottom = compose.onNodeWithText("Registro").getUnclippedBoundsInRoot().bottom
            compose.runOnIdle {
                val content = compose.activity.findViewById<View>(android.R.id.content)
                val insets = checkNotNull(ViewCompat.getRootWindowInsets(content)).getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
                assertTrue(tabBottom.value * content.resources.displayMetrics.density <= content.height - insets.bottom)
            }
            compose.onNodeWithTag("create-project").performScrollTo().performClick()
            val projectName = compose.onNode(hasText("Nombre del proyecto") and hasSetTextAction())
            projectName.performScrollTo().assertIsDisplayed().performClick().performTextInput("Proyecto de prueba")

            repeat(5) { index ->
                visibleButton("+ Añadir tarea").performClick()
                val taskName = compose.onNode(hasText("Nombre de la tarea") and hasSetTextAction())
                taskName.performScrollTo().performClick().performTextInput("Tarea inicial ${index + 1}")
                visibleButton("Añadir tarea").performClick()
            }
            compose.onNodeWithText("Tarea inicial 5").performScrollTo().assertIsDisplayed()

            projectName.performScrollTo().assertTextContains("Proyecto de prueba")
            visibleButton("Cancelar")
            visibleButton("Crear proyecto").performClick()
            // La validación del formulario permite verificar el envío sin un backend.
            compose.onNodeWithText("Ingresa un cliente de entre 1 y 255 caracteres.", substring = true).assertExists()
            projectName.performScrollTo().assertTextContains("Proyecto de prueba")
            button("Cancelar").performScrollTo().performClick()
            compose.onNode(isDialog()).assertDoesNotExist()
        } finally {
            database.close()
        }
    }

    private fun button(text: String) = compose.onNode(hasText(text) and hasClickAction() and hasAnyAncestor(isDialog()))

    private fun visibleButton(text: String): SemanticsNodeInteraction {
        val button = button(text)
        // El IME cambia el alto y puede volver a desplazar el campo enfocado durante su animación.
        compose.waitUntil(5_000) { button.performScrollTo().isDisplayed() }
        return button
    }
}
