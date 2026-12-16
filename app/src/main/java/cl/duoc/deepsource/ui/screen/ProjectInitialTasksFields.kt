package cl.duoc.deepsource.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cl.duoc.deepsource.domain.model.InitialTaskDraft
import cl.duoc.deepsource.domain.model.MAX_INITIAL_TASKS
import cl.duoc.deepsource.domain.model.toTimeLabel
import cl.duoc.deepsource.domain.model.validateCatalogFields
import cl.duoc.deepsource.ui.component.BalancedActions
import cl.duoc.deepsource.ui.component.DialogPrimaryButton
import cl.duoc.deepsource.ui.component.OutlineAction
import cl.duoc.deepsource.ui.component.OutlineActionButton
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFFFC36A
import cl.duoc.deepsource.ui.theme.DeepSourceTextBright01
import cl.duoc.deepsource.ui.theme.DeepSourceVioletAccent01
import cl.duoc.deepsource.ui.viewmodel.CreateProjectUiState
import java.util.UUID

@Composable
internal fun ProjectInitialTasksFields(
    tasks: List<InitialTaskDraft>,
    enabled: Boolean,
    onChange: (List<InitialTaskDraft>) -> Unit
) {
    var editorOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<InitialTaskDraft?>(null) }
    var editorState by remember { mutableStateOf(CreateProjectUiState()) }
    val focus = LocalFocusManager.current

    fun openEditor(task: InitialTaskDraft?) {
        focus.clearFocus()
        editing = task
        editorState = CreateProjectUiState()
        editorOpen = true
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Tareas", color = DeepSourceTextBright01, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        if (tasks.isEmpty()) {
            Text("Si no añades tareas, se creará «Trabajo general» con las horas del proyecto.",
                color = DeepSourceVioletAccent01, fontSize = 12.sp)
        } else {
            Text("Total estimado de tareas · ${(tasks.sumOf { it.estimatedHours } * 60).toTimeLabel()}",
                color = DeepSourceVioletAccent01, fontSize = 12.sp)
        }
        for (task in tasks) key(task.id) {
            TaskCatalogCard(task.asTask(""), actions = {
                BalancedActions {
                    OutlineActionButton("Editar", onClick = { openEditor(task) }, enabled = enabled,
                        action = OutlineAction.Edit, modifier = Modifier.testTag("edit-initial-task"))
                    OutlineActionButton("Retirar", onClick = { onChange(tasks.filterNot { it.id == task.id }) },
                        enabled = enabled, action = OutlineAction.Delete, modifier = Modifier.testTag("remove-initial-task"))
                }
            })
        }
        if (tasks.size == MAX_INITIAL_TASKS) {
            Text("Llegaste al máximo de $MAX_INITIAL_TASKS tareas iniciales.",
                color = DeepSourceColor_FFFFC36A, fontSize = 12.sp)
        }
        DialogPrimaryButton("+ Añadir tarea", onClick = { openEditor(null) }, enabled = enabled && tasks.size < MAX_INITIAL_TASKS)
    }

    if (editorOpen) {
        TaskEditorDialog(editing?.asTask(""), editorState, onDismiss = { editorOpen = false },
            createLabel = "Añadir tarea") { name, description, hours ->
            val estimate = hours.toIntOrNull()
            val fields = validateCatalogFields(name, null, description, estimate)
            if (!fields.valid || estimate == null) {
                editorState = CreateProjectUiState(fields = fields)
            } else {
                val original = editing
                val draft = InitialTaskDraft(original?.id ?: UUID.randomUUID().toString(),
                    name.trim(), description.trim(), estimate)
                onChange(if (original == null) tasks + draft else tasks.map { if (it.id == draft.id) draft else it })
                editorOpen = false
            }
        }
    }
}
