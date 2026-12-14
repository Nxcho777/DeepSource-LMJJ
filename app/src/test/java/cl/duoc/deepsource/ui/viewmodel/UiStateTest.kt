package cl.duoc.deepsource.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import cl.duoc.deepsource.notification.notificationContent
import cl.duoc.deepsource.domain.model.Project
import cl.duoc.deepsource.ui.screen.notificationSwitchChecked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiStateTest {
    @Test
    fun catalogSeparatesInitialLoadingCacheRefreshEmptyAndFailures() {
        val loading = WorkspaceUiState(catalogRequest = CatalogRequest.Loading())
        val cached = Project("cached", "Local", "", "", 0, 60)
        val ready = loading.copy(isLoading = false)
        assertEquals(CatalogPhase.INITIAL, loading.catalogPhase(false))
        assertEquals(CatalogPhase.INITIAL, ready.catalogPhase(false))
        assertEquals(CatalogPhase.REFRESHING, ready.copy(projects = listOf(cached)).catalogPhase(true))
        assertEquals(CatalogPhase.CONTENT, ready.copy(catalogRequest = CatalogRequest.Ready).catalogPhase(true))
        assertEquals(CatalogPhase.EMPTY, ready.copy(catalogRequest = CatalogRequest.Ready).catalogPhase(false))
        assertEquals(CatalogPhase.REFRESHING, ready.copy(catalogRequest = CatalogRequest.Loading(true)).catalogPhase(false))
        val failed = ready.copy(catalogRequest = CatalogRequest.Failed("Sin conexión", offline = true))
        assertEquals(CatalogPhase.OFFLINE, failed.catalogPhase(true))
        assertEquals(CatalogPhase.ERROR, failed.catalogPhase(false))
        val denied = failed.copy(projects = listOf(cached), catalogRequest = CatalogRequest.Failed("Denegado", false, true))
        assertTrue(denied.projectsByCategory.isEmpty())
        assertEquals(null, denied.selectedProject)
    }

    @Test
    fun projectCategoriesKeepArchivedSeparateAndPreserveManualCompletion() {
        val active = Project("active", "Activo", "", "", 0, 60)
        val atLimit = active.copy(id = "limit", registeredMinutes = 60)
        val completed = atLimit.copy(id = "done", isCompleted = true)
        val archived = active.copy(id = "archived", archived = true)
        val archivedCompleted = completed.copy(id = "archived-done", archived = true)
        val state = WorkspaceUiState(projects = listOf(archived, atLimit, archivedCompleted, active, completed),
            selectedProjectId = archived.id)
        val groups = state.projectsByCategory

        assertEquals(listOf(atLimit, active), groups[ProjectCategory.ACTIVE])
        assertEquals(listOf(completed), groups[ProjectCategory.COMPLETED])
        assertEquals(listOf(archived, archivedCompleted), groups[ProjectCategory.ARCHIVED])
        assertEquals(state.projects.size, groups.values.flatten().distinctBy(Project::id).size)
        assertEquals(listOf(completed), state.profileProjects)
        assertEquals(atLimit, state.selectedProject)
        assertEquals(null, state.copy(projects = listOf(archived, archivedCompleted)).selectedProject)
    }

    @Test
    fun notificationSwitchStaysOffOnFirstStartAndWhenAndroidBlocksNotifications() {
        assertFalse(notificationSwitchChecked(false, false))
        assertFalse(notificationSwitchChecked(false, true))
        assertFalse(notificationSwitchChecked(true, false))
        assertTrue(notificationSwitchChecked(true, true))
    }

    @Test
    fun notificationTextUsesSavedDurationAndProject() {
        assertEquals("Se registraron 1 h 30 min en App Boreal", notificationContent(90, "App Boreal"))
        assertEquals("Se registraron 45 min en Proyecto Atlas", notificationContent(45, "Proyecto Atlas"))
    }

    @Test
    fun timeValidationRejectsEmptyTaskAndInvalidDuration() {
        assertFalse(RegisterTimeUiState(task = "Trabajo").isValid)
        assertFalse(RegisterTimeUiState(hours = "24", minutes = "00", task = "Trabajo", selectedTaskId = "task-1").isValid)
        assertFalse(RegisterTimeUiState(hours = "01", minutes = "60", task = "Trabajo", selectedTaskId = "task-1").isValid)
        assertFalse(RegisterTimeUiState(hours = "01", minutes = "30", task = "  ").isValid)
        assertTrue(RegisterTimeUiState(hours = "01", minutes = "30", task = "Trabajo", selectedTaskId = "task-1").isValid)
        assertEquals(90, RegisterTimeUiState(hours = "01", minutes = "30").durationMinutes)
    }

    @Test
    fun taskErrorRequiresAnActualSelectionAfterOpeningThePicker() {
        assertEquals(null, RegisterTimeUiState(task = "").taskError)
        assertEquals("Selecciona una tarea disponible.", RegisterTimeUiState(taskTouched = true).taskError)
        assertEquals("Selecciona una tarea disponible.", RegisterTimeUiState(task = "Diseño", taskTouched = true).taskError)
        assertEquals(null, RegisterTimeUiState(task = "Diseño", selectedTaskId = "task-1", taskTouched = true).taskError)
    }

    @Test
    fun credentialsAreNotPrefilledAndRegistrationReportsEachField() {
        val blank = validateAuthForm(LoginUiState(form = AuthForm.REGISTER))
        assertTrue(blank.username.isEmpty())
        assertTrue(blank.password.isEmpty())
        assertTrue(blank.usernameError != null)
        assertTrue(blank.passwordError != null)
        assertTrue(blank.nameError != null)
        assertTrue(blank.confirmationError != null)
        val valid = validateAuthForm(LoginUiState(form = AuthForm.REGISTER, username = "test@example.com",
            name = "Nombre", password = "ExamplePassword42!", confirmation = "ExamplePassword42!"))
        assertEquals(null, valid.usernameError)
        assertEquals(null, valid.passwordError)
        assertEquals(null, valid.nameError)
        assertEquals(null, valid.confirmationError)
        assertEquals(null, validateAuthForm(LoginUiState(form = AuthForm.RESET)).passwordError)
    }
}
