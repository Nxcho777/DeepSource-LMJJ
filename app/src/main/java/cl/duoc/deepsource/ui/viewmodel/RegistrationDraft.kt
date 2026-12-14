package cl.duoc.deepsource.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import cl.duoc.deepsource.domain.model.ProjectTask
import cl.duoc.deepsource.domain.model.RegistrationDates
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class RegistrationDraft(private val savedState: SavedStateHandle, ownerId: String?) {
    val state = MutableStateFlow(
        RegisterTimeUiState(
            userId = ownerId ?: savedState["userId"] ?: "",
            date = savedState["date"] ?: RegistrationDates().defaultDate.toString(),
            hours = savedState["hours"] ?: "00",
            minutes = savedState["minutes"] ?: "00",
            task = savedState["task"] ?: "",
            selectedTaskId = savedState["selectedTaskId"],
            description = savedState["description"] ?: ""
        )
    )

    fun change(key: String, value: String, update: (RegisterTimeUiState) -> RegisterTimeUiState) {
        savedState[key] = value
        state.update(update)
    }

    fun clearTask() {
        savedState.remove<String>("selectedTaskId")
        savedState.remove<String>("task")
        state.update { it.copy(selectedTaskId = null, task = "", taskTouched = false) }
    }

    fun selectTask(task: ProjectTask) {
        savedState["selectedTaskId"] = task.id
        change("task", task.name) { it.copy(selectedTaskId = task.id, task = task.name, taskTouched = false) }
    }

    private fun clearEntryFields() {
        listOf("hours", "minutes", "task", "selectedTaskId", "description")
            .forEach { savedState.remove<String>(it) }
    }

    fun clear() {
        clearEntryFields()
        savedState.remove<String>("date")
        savedState.remove<String>("userId")
        state.value = RegisterTimeUiState()
    }

    fun recordReceipt(receipt: TimeReceipt) {
        clearEntryFields()
        state.update { RegisterTimeUiState(userId = it.userId, date = it.date, receipt = receipt) }
    }
}
