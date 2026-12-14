package cl.duoc.deepsource.navigation

import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cl.duoc.deepsource.MainActivity
import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import org.junit.Rule
import org.junit.Test

class ProtectedNavigationTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun directWorkspaceIntentStillRequiresAuthentication() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        FirebaseAuthRepository.get(context).signOut()
        val deepLink = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_DESTINATION, AppDestination.RegisterTime.route)
            .putExtra(MainActivity.EXTRA_PROJECT_ID, "outside-project")
        ActivityScenario.launch<MainActivity>(deepLink).use {
            compose.waitUntil(15_000) { compose.onAllNodesWithText("LOGIN").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("NUEVO REGISTRO").assertDoesNotExist()
        }
    }
}
