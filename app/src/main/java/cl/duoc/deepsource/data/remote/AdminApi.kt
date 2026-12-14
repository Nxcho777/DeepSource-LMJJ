package cl.duoc.deepsource.data.remote

import cl.duoc.deepsource.domain.model.UserRole
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

internal interface AdminApi {
    @GET("api/v1/accounts")
    suspend fun accounts(@Query("q") query: String, @Query("cursor") cursor: String?): AdminAccountPage

    @GET("api/v1/accounts/{uid}/assignments")
    suspend fun assignments(@Path("uid") uid: String): AdminAssignments

    @GET("api/v1/projects?includeArchived=true")
    suspend fun projects(): List<AdminProject>

    @PUT("api/v1/accounts/{uid}/role")
    suspend fun setRole(@Path("uid") uid: String, @Body request: RoleUpdate)

    @PUT("api/v1/projects/{id}/assignments/{uid}")
    suspend fun setAssignment(@Path("id") projectId: String, @Path("uid") uid: String, @Body request: AssignmentUpdate)
}

internal data class AdminAccount(
    val uid: String, val name: String, val email: String, val role: UserRole?, val emailVerified: Boolean, val disabled: Boolean
) {
    val label: String get() = name.ifBlank { email.ifBlank { uid } }
}

internal data class AdminAccountPage(val users: List<AdminAccount>, val nextCursor: String?)
internal data class AdminAssignments(val account: AdminAccount, val projectIds: List<String>)
internal data class AdminProject(val id: String, val name: String, val archived: Boolean)
internal data class RoleUpdate(val role: UserRole)
internal data class AssignmentUpdate(val assigned: Boolean)
