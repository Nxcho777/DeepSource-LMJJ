package cl.duoc.deepsource.data.remote

import cl.duoc.deepsource.data.local.TimeEntryEntity
import cl.duoc.deepsource.domain.model.SyncState
import cl.duoc.deepsource.domain.model.TimeEntry
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.UserRole
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PUT
import retrofit2.http.Path

interface WorkspaceApi {
    @GET("api/v1/accounts/me")
    suspend fun profile(): ProfileDto

    @PUT("api/v1/accounts/me/profile")
    suspend fun rename(@Body request: ProfileUpdate): ProfileDto

    @GET("api/v1/projects/{id}/worklog")
    suspend fun worklog(@Path("id") projectId: String): WorklogDto

    @PUT("api/v1/projects/{projectId}/entries/{id}")
    suspend fun upload(@Path("projectId") projectId: String, @Path("id") id: String, @Body entry: TimeUpload): TimeEntryDto
}

data class ProfileDto(val uid: String, val name: String, val email: String, val role: UserRole) {
    fun toDomain() = User(uid, name, email, role)
}

data class ProfileUpdate(val name: String)

data class WorklogDto(val project: ProjectDto, val entries: List<TimeEntryDto>, val participants: Map<String, String> = emptyMap())

data class TimeUpload(val taskId: String, val minutes: Int, val date: String, val note: String)

data class TimeEntryDto(
    val id: String,
    val projectId: String,
    val taskId: String,
    val userId: String,
    val minutes: Int,
    val date: String,
    val note: String
) {
    fun toEntity() = TimeEntryEntity(id, projectId, userId, minutes, date, note, taskId, SyncState.SYNCED.name)
    fun toDomain() = TimeEntry(id, projectId, userId, minutes, date, note, taskId, SyncState.SYNCED)
}
