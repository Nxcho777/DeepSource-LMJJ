package cl.duoc.deepsource.domain.model

enum class SyncState {
    LOCAL_ONLY, PENDING, SYNCED, REJECTED
}

data class TimeEntry(
    val id: String,
    val projectId: String,
    val userId: String,
    val durationMinutes: Int,
    val date: String,
    val note: String,
    val taskId: String? = null,
    val syncState: SyncState = SyncState.LOCAL_ONLY
)
