package cl.duoc.deepsource.ui.screen

import cl.duoc.deepsource.ui.component.ActionGlyph

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cl.duoc.deepsource.domain.model.Project
import cl.duoc.deepsource.domain.model.ProjectTask
import cl.duoc.deepsource.ui.theme.DeepSourceBlueSurface01
import cl.duoc.deepsource.ui.theme.DeepSourceTextBright01
import cl.duoc.deepsource.ui.viewmodel.WorkspaceViewModel
import cl.duoc.deepsource.ui.viewmodel.CatalogRequest
import cl.duoc.deepsource.ui.viewmodel.CatalogPhase
import cl.duoc.deepsource.ui.viewmodel.phase
import cl.duoc.deepsource.ui.component.CatalogFeedback
import cl.duoc.deepsource.ui.component.BalancedActions
import cl.duoc.deepsource.ui.component.DialogPrimaryButton
import cl.duoc.deepsource.ui.component.OutlineAction
import cl.duoc.deepsource.ui.component.OutlineActionButton
import cl.duoc.deepsource.ui.component.SkeletonRows
import cl.duoc.deepsource.ui.component.SkeletonKind

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun ProjectTasksSection(
    project: Project,
    tasks: List<ProjectTask>,
    canManageTasks: Boolean,
    viewModel: WorkspaceViewModel
) {
    val catalog by viewModel.projectTasksState.collectAsStateWithLifecycle()
    val operation by viewModel.taskState.collectAsStateWithLifecycle()
    val request = catalog?.takeIf { it.projectId == project.id }?.request ?: CatalogRequest.Loading()
    val canView = !request.accessDenied
    val canRemove = canView && canManageTasks && !project.archived
    val canEdit = canRemove && !project.isCompleted
    val activeTasks = tasks.filterNot(ProjectTask::archived)
    val phase = request.phase(canView && activeTasks.isNotEmpty())
    var editorOpen by remember(project.id) { mutableStateOf(false) }
    var editing by remember(project.id) { mutableStateOf<ProjectTask?>(null) }
    var removing by remember(project.id) { mutableStateOf<ProjectTask?>(null) }

    LaunchedEffect(project.id) { viewModel.refreshProjectTasks(project.id) }
    LaunchedEffect(operation.createdProjectId) {
        if (operation.createdProjectId != null && (editorOpen || removing != null)) {
            editorOpen = false
            removing = null
            viewModel.resetTaskState()
        }
    }

    fun edit(task: ProjectTask?) {
        viewModel.resetTaskState()
        editing = task
        editorOpen = true
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                "Tareas", color = DeepSourceTextBright01, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.CenterVertically).semantics { heading() }
            )
            if (canEdit) {
                DialogPrimaryButton(
                    "Crear tarea",
                    glyph = ActionGlyph.Add,
                    onClick = { edit(null) },
                    modifier = Modifier.align(Alignment.CenterVertically),
                    shape = RoundedCornerShape(12.dp),
                    enabled = !operation.isSaving
                )
            }
        }
        CatalogFeedback(phase, request, retry = { viewModel.refreshProjectTasks(project.id) })
        if (canView) {
            if (phase == CatalogPhase.INITIAL) SkeletonRows(SkeletonKind.TASK)
            if (phase == CatalogPhase.EMPTY) {
                Text("Aún no hay tareas en este proyecto.", color = DeepSourceBlueSurface01, fontSize = 12.sp)
            }
            activeTasks.forEach { task ->
                val actions: (@Composable () -> Unit)? = if (canRemove) {
                    {
                        BalancedActions {
                            if (canEdit) {
                                OutlineActionButton("Editar", onClick = { edit(task) }, enabled = !operation.isSaving,
                                    action = OutlineAction.Edit, glyph = ActionGlyph.Edit, modifier = Modifier.testTag("edit-task-${task.id}"))
                            }
                            OutlineActionButton(
                                "Eliminar",
                                onClick = {
                                    viewModel.resetTaskState()
                                    removing = task
                                },
                                enabled = !operation.isSaving,
                                action = OutlineAction.Delete,
                                glyph = ActionGlyph.Delete,
                                modifier = Modifier.testTag("delete-task-${task.id}")
                            )
                        }
                    }
                } else null
                TaskCatalogCard(task, actions = actions)
            }
        }
    }

    if (canEdit && editorOpen) {
        TaskEditorDialog(editing, operation, onDismiss = { editorOpen = false }) { name, description, hours ->
            viewModel.saveProjectTask(project.id, name, description, hours, editing)
        }
    }
    if (canRemove) removing?.let { task ->
        TaskRemovalDialog(task, onDismiss = { removing = null }, onConfirm = { viewModel.deleteProjectTask(task) },
            busy = operation.isSaving, error = operation.error)
    }
}
