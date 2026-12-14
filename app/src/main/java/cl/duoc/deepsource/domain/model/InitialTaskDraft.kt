package cl.duoc.deepsource.domain.model

internal const val MAX_INITIAL_TASKS = 100

data class InitialTaskDraft(
    val id: String,
    val name: String,
    val description: String,
    val estimatedHours: Int
) {
    fun asTask(projectId: String) = ProjectTask(id, projectId, name, description, estimatedHours * 60)
}
