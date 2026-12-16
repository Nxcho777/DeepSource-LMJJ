package cl.duoc.deepsource.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cl.duoc.deepsource.ui.component.ConfirmDeleteButton
import cl.duoc.deepsource.ui.component.DeepSourceAlertDialog
import cl.duoc.deepsource.ui.component.DialogActions
import cl.duoc.deepsource.ui.component.DialogGlassOpacity
import cl.duoc.deepsource.ui.component.DialogPrimaryButton
import cl.duoc.deepsource.ui.component.DialogTextButton
import cl.duoc.deepsource.ui.component.ResizingDialog
import cl.duoc.deepsource.domain.model.ProjectTask
import cl.duoc.deepsource.domain.model.toTimeLabel
import cl.duoc.deepsource.ui.theme.DeepSourceColor_26FFFFFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_90142035
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF080D1C
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF42C7B8
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFAEB9D0
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFE43939
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFF7FAFF
import cl.duoc.deepsource.ui.theme.DeepSourceTextMuted
import cl.duoc.deepsource.ui.viewmodel.CreateProjectUiState

@Composable
internal fun TaskCatalogCard(
    task: ProjectTask,
    actions: (@Composable () -> Unit)? = null,
    onSelect: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(14.dp)
    val compact = actions != null

    Column(
        modifier = Modifier.fillMaxWidth().clip(shape)
            .background(DeepSourceColor_90142035.copy(alpha = 0.70f))
            .border(1.dp, DeepSourceColor_26FFFFFF, shape)
    ) {
        Row(
            Modifier.fillMaxWidth()
                .then(
                    if (onSelect != null)
                        Modifier.heightIn(min = 48.dp).clickable(onClick = onSelect)
                    else Modifier
                )
                .padding(
                    horizontal = if (compact) 12.dp else 14.dp,
                    vertical = if (compact) 8.dp else 12.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                Modifier.weight(1f)
                    .then(
                        if (compact) Modifier.alignByBaseline()
                        else Modifier
                    ),
                verticalArrangement = Arrangement.spacedBy(
                    if (compact) 2.dp else 3.dp
                )
            ) {
                Text(
                    task.name,
                    color = DeepSourceColor_FFF7FAFF,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )

                if (task.description.isNotBlank()) {
                    Text(
                        task.description,
                        color = DeepSourceColor_FFAEB9D0,
                        fontSize = 11.sp,
                        maxLines = if (onSelect != null) 2 else Int.MAX_VALUE
                    )
                }
            }

            Text(
                task.estimatedMinutes.toTimeLabel(),
                color = DeepSourceColor_FFAEB9D0,
                fontSize = 12.sp,
                modifier = if (compact) Modifier.alignByBaseline()
                    else Modifier
            )
        }

        if (actions != null) {
            Box(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .height(1.dp)
                    .background(DeepSourceColor_26FFFFFF)
            )

            Box(
                Modifier.fillMaxWidth()
                    .padding(
                        start = 12.dp,
                        end = 12.dp,
                        top = 2.dp,
                        bottom = 6.dp
                    )
            ) {
                actions()
            }
        }
    }
}

@Composable
internal fun TaskEditorDialog(
    existing: ProjectTask?,
    state: CreateProjectUiState,
    onDismiss: () -> Unit,
    createLabel: String = "Crear tarea",
    onSave: (name: String, description: String, hours: String) -> Unit
) {
    var name by rememberSaveable(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var description by rememberSaveable(existing?.id) { mutableStateOf(existing?.description.orEmpty()) }
    var hours by rememberSaveable(existing?.id) { mutableStateOf(existing?.let { (it.estimatedMinutes / 60).toString() } ?: "1") }
    val shape = RoundedCornerShape(22.dp)
    val fieldShape = RoundedCornerShape(14.dp)
    val colors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = DeepSourceColor_FFF7FAFF, unfocusedTextColor = DeepSourceColor_FFF7FAFF,
        focusedLabelColor = DeepSourceColor_FF42C7B8, unfocusedLabelColor = DeepSourceColor_FFAEB9D0,
        focusedBorderColor = DeepSourceColor_FF42C7B8, unfocusedBorderColor = DeepSourceColor_26FFFFFF,
        cursorColor = DeepSourceColor_FF42C7B8,
        focusedContainerColor = DeepSourceColor_90142035, unfocusedContainerColor = DeepSourceColor_90142035
    )
    val nameError = state.fields?.name
    val descriptionError = state.fields?.description
    val hoursError = state.fields?.hours
    ResizingDialog(onDismissRequest = { if (!state.isSaving) onDismiss() }) {
        val focus = LocalFocusManager.current
        Column(
            Modifier.testTag("task-editor").fillMaxWidth().clip(shape).background(DeepSourceColor_FF080D1C.copy(alpha = DialogGlassOpacity))
                .border(1.dp, DeepSourceColor_26FFFFFF, shape).verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(if (existing == null) "Nueva tarea" else "Editar tarea", color = DeepSourceColor_FFF7FAFF,
                fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Text("Organiza el trabajo dentro de tu proyecto.", color = DeepSourceColor_FFAEB9D0, fontSize = 12.sp)
            OutlinedTextField(name, { name = it }, label = { Text("Nombre de la tarea") }, singleLine = true,
                isError = nameError != null, supportingText = nameError?.let { { Text("⚠  $it") } },
                modifier = Modifier.fillMaxWidth(), shape = fieldShape, colors = colors)
            OutlinedTextField(description, { description = it }, label = { Text("Descripción") }, maxLines = 3,
                isError = descriptionError != null, supportingText = descriptionError?.let { { Text("⚠  $it") } },
                modifier = Modifier.fillMaxWidth(), shape = fieldShape, colors = colors)
            OutlinedTextField(hours, { hours = it.filter(Char::isDigit) }, label = { Text("Horas estimadas") }, singleLine = true,
                isError = hoursError != null, supportingText = hoursError?.let { { Text("⚠  $it") } },
                modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = fieldShape, colors = colors)
            state.error?.let { Text(it, color = DeepSourceColor_FFE43939, fontSize = 12.sp) }
            DialogActions {
                DialogTextButton("Cancelar", onClick = onDismiss, enabled = !state.isSaving,
                    textColor = DeepSourceTextMuted)
                DialogPrimaryButton(
                    text = if (state.isSaving) "Guardando..." else if (existing == null) createLabel else "Guardar cambios",
                    onClick = {
                        focus.clearFocus()
                        onSave(name, description, hours)
                    },
                    enabled = !state.isSaving,
                    shape = fieldShape,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
internal fun TaskRemovalDialog(
    task: ProjectTask,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    busy: Boolean = false,
    error: String? = null
) {
    DeepSourceAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Eliminar tarea") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("¿Eliminar \"${task.name}\" del catálogo? Sus horas se conservan.")
                error?.let { Text(it, color = DeepSourceColor_FFE43939, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            ConfirmDeleteButton(if (busy) "Eliminando..." else "Eliminar", onClick = onConfirm,
                enabled = !busy, modifier = Modifier.testTag("confirm-remove-task"))
        },
        dismissButton = { DialogTextButton("Cancelar", onClick = onDismiss, enabled = !busy, textColor = DeepSourceTextMuted) }
    )
}
