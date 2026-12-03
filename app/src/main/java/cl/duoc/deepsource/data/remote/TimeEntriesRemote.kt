package cl.duoc.deepsource.data.remote

import cl.duoc.deepsource.BuildConfig
import cl.duoc.deepsource.domain.model.TimeEntry
import com.google.gson.annotations.SerializedName
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Query
import retrofit2.http.Path

data class RemoteTimeEntry(
    val id: String,
    @SerializedName("user_id") val userId: String,
    @SerializedName("project_id") val projectId: String,
    @SerializedName("task_id") val taskId: String?,
    @SerializedName("work_date") val workDate: String,
    @SerializedName("duration_minutes") val durationMinutes: Int,
    val note: String,
    @SerializedName("user_name") val userName: String? = null
) {
    fun toDomain() = TimeEntry(id, projectId, userId, durationMinutes, workDate, note, taskId)
}

data class NewTimeEntryRequest(
    val id: String,
    val projectId: String,
    val taskId: String,
    val workDate: String,
    val durationMinutes: Int,
    val note: String
)

data class TimeEntryPermissions(
    val canRegisterTime: Boolean,
    val canReadTeamHistory: Boolean = false,
    val canManageProjects: Boolean = false
)

private interface TimeEntriesApi {


    @GET("api/v1/time-entries/projects/{projectId}")
    suspend fun projectHistory(
        @Header("Authorization") authorization: String,
        @Path("projectId") projectId: String,
        @Query("offset") offset: Int
    ): List<RemoteTimeEntry>
    @GET("api/v1/time-entries")
    suspend fun list(
        @Header("Authorization") authorization: String,
        @Query("offset") offset: Int
    ): List<RemoteTimeEntry>

    @GET("api/v1/time-entries/permissions")
    suspend fun permissions(@Header("Authorization") authorization: String): TimeEntryPermissions

    @POST("api/v1/time-entries")
    suspend fun create(
        @Header("Authorization") authorization: String,
        @Body request: NewTimeEntryRequest
    ): RemoteTimeEntry

    @POST("api/v1/projects")
    suspend fun createProject(@Header("Authorization") authorization: String, @Body project: ProjectDto): ProjectDto

    @retrofit2.http.PUT("api/v1/projects/{id}")
    suspend fun updateProject(@Header("Authorization") authorization: String,
                              @Path("id") id: String, @Body project: ProjectDto): ProjectDto

    @GET("api/v1/projects?includeArchived=true")
    suspend fun projects(@Header("Authorization") authorization: String): List<ProjectDto>

    @GET("api/v1/tasks?includeArchived=true")
    suspend fun tasks(@Header("Authorization") authorization: String): List<TaskDto>
}

object TimeEntriesRemote {
    private const val PAGE_SIZE = 100

    private val projectsApi by lazy {
        NetworkClients.retrofit(BuildConfig.PROJECTS_URL).create(TimeEntriesApi::class.java)
    }
    private val tasksApi by lazy {
        NetworkClients.retrofit(BuildConfig.TASKS_URL).create(TimeEntriesApi::class.java)
    }

    suspend fun permissions(token: String): TimeEntryPermissions =
        projectsApi.permissions("Bearer $token")
    suspend fun canRegister(token: String): Boolean =
        permissions(token).canRegisterTime

    suspend fun projectHistory(token: String, projectId: String): List<RemoteTimeEntry> {
        val entries = mutableListOf<RemoteTimeEntry>()
        while (true) {
            val page = projectsApi.projectHistory("Bearer $token", projectId, entries.size)
            entries.addAll(page)
            if (page.size < PAGE_SIZE) return entries
        }
    }

    suspend fun projects(token: String) = projectsApi.projects("Bearer $token")

    suspend fun createProject(token: String, project: ProjectDto) =
        projectsApi.createProject("Bearer $token", project)

    suspend fun updateProject(token: String, project: ProjectDto) =
        projectsApi.updateProject("Bearer $token", project.id, project)

    suspend fun tasks(token: String) = tasksApi.tasks("Bearer $token")

    suspend fun create(token: String, request: NewTimeEntryRequest) =
        projectsApi.create("Bearer $token", request)

    suspend fun list(accessToken: String): List<RemoteTimeEntry> {
        val entries = mutableListOf<RemoteTimeEntry>()
        while (true) {
            val page = projectsApi.list("Bearer $accessToken", entries.size)
            entries.addAll(page)
            if (page.size < PAGE_SIZE) return entries
        }
    }
}