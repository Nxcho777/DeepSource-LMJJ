package cl.duoc.deepsource.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cl.duoc.deepsource.domain.model.Project
import cl.duoc.deepsource.domain.model.ProjectTask
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFE43939
import cl.duoc.deepsource.ui.theme.DeepSourceBlueSurface01
import cl.duoc.deepsource.ui.theme.DeepSourceTeal
import cl.duoc.deepsource.ui.viewmodel.WorkspaceViewModel
import cl.duoc.deepsource.ui.viewmodel.CatalogRequest
import cl.duoc.deepsource.ui.viewmodel.CatalogPhase
import cl.duoc.deepsource.ui.viewmodel.phase
import cl.duoc.deepsource.ui.component.CatalogFeedback
import cl.duoc.deepsource.ui.component.SkeletonRows
import cl.duoc.deepsource.ui.component.SkeletonKind

@Composable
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
        CatalogFeedback(phase, request, retry = { viewModel.refreshProjectTasks(project.id) })
        if (canEdit) {
            TextButton(onClick = { edit(null) }, enabled = !operation.isSaving,
                modifier = Modifier.align(Alignment.End)) {
                Text("+ Crear nueva tarea", color = DeepSourceTeal)
            }
        }
        if (canView) {
            if (phase == CatalogPhase.INITIAL) SkeletonRows(SkeletonKind.TASK)
            if (phase == CatalogPhase.EMPTY) {
                Text("Aún no hay tareas en este proyecto.", color = DeepSourceBlueSurface01, fontSize = 12.sp)
            }
            activeTasks.forEach { task ->
                TaskCatalogCard(task)
                if (canRemove) {
                    Row {
                        if (canEdit) {
                            TextButton(onClick = { edit(task) }, enabled = !operation.isSaving,
                                modifier = Modifier.testTag("edit-task-${task.id}")) {
                                Text("Editar", color = DeepSourceTeal)
                            }
                        }
                        TextButton(onClick = {
                            viewModel.resetTaskState()
                            removing = task
                        }, enabled = !operation.isSaving, modifier = Modifier.testTag("delete-task-${task.id}")) {
                            Text("Eliminar", color = DeepSourceColor_FFE43939)
                        }
                    }
                }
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
