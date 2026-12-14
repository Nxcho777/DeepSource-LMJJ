package cl.duoc.deepsource.data.remote

import cl.duoc.deepsource.data.auth.AuthRepository
import cl.duoc.deepsource.data.local.ProjectEntity
import cl.duoc.deepsource.data.local.ProjectTaskEntity
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.*
import java.util.concurrent.TimeUnit

data class ProjectDto(
    val id: String,
    val name: String,
    val description: String,
    val client: String,
    val totalMinutes: Int,
    val iconIndex: Int,
    val isCompleted: Boolean,
    val archived: Boolean = false,
    val registeredMinutes: Int? = null
) {
    fun toEntity(registeredMinutes: Int) =
        ProjectEntity(id, name, description, client, registeredMinutes, totalMinutes, isCompleted, iconIndex, archived)
}

data class TaskDto(
    val id: String,
    val projectId: String,
    val name: String,
    val description: String,
    val estimatedMinutes: Int,
    val archived: Boolean = false
) {
    fun toEntity() = ProjectTaskEntity(id, projectId, name, description, estimatedMinutes, archived)
}

data class InitialTaskDto(val id: String, val name: String, val description: String, val estimatedMinutes: Int)
data class CreateProjectWithTasks(val project: ProjectDto, val tasks: List<InitialTaskDto>)

fun ProjectEntity.toDto() = ProjectDto(id, name, description, client, totalMinutes, iconIndex, isCompleted, archived)
fun ProjectTaskEntity.toDto() = TaskDto(id, projectId, name, description, estimatedMinutes, archived)

interface ProjectsApi {
    @GET("api/v1/projects")
    suspend fun list(@Query("includeArchived") includeArchived: Boolean = true): List<ProjectDto>

    @GET("api/v1/projects/{id}")
    suspend fun get(@Path("id") id: String): ProjectDto

    @POST("api/v1/projects")
    suspend fun create(@Body project: ProjectDto): ProjectDto

    @POST("api/v1/projects/with-initial-tasks")
    suspend fun createWithTasks(@Body request: CreateProjectWithTasks): ProjectDto

    @PUT("api/v1/projects/{id}")
    suspend fun update(@Path("id") id: String, @Body project: ProjectDto): ProjectDto

    @DELETE("api/v1/projects/{id}")
    suspend fun delete(@Path("id") id: String)
}

interface TasksApi {
    @GET("api/v1/tasks")
    suspend fun listAll(@Query("includeArchived") includeArchived: Boolean = true): List<TaskDto>

    @GET("api/v1/projects/{projectId}/tasks")
    suspend fun list(
        @Path("projectId") projectId: String,
        @Query("includeArchived") includeArchived: Boolean = true
    ): List<TaskDto>

    @GET("api/v1/projects/{projectId}/tasks/{id}")
    suspend fun get(@Path("projectId") projectId: String, @Path("id") id: String): TaskDto

    @POST("api/v1/projects/{projectId}/tasks")
    suspend fun create(@Path("projectId") projectId: String, @Body task: TaskDto): TaskDto

    @PUT("api/v1/projects/{projectId}/tasks/{id}")
    suspend fun update(@Path("projectId") projectId: String, @Path("id") id: String, @Body task: TaskDto): TaskDto

    @DELETE("api/v1/projects/{projectId}/tasks/{id}")
    suspend fun delete(@Path("projectId") projectId: String, @Path("id") id: String)
}

data class HolidayDto(
    val date: String,
    val name: String,
    val nationalHoliday: Boolean,
    val holidayTypes: List<String>
)

interface HolidaysApi {
    @GET("api/v4/Holidays/CL/{year}")
    suspend fun list(@Path("year") year: Int): List<HolidayDto>
}

object NetworkClients {
    private val http = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .build()

    fun retrofit(baseUrl: String): Retrofit = Retrofit.Builder().baseUrl(baseUrl)
        .client(http).addConverterFactory(GsonConverterFactory.create()).build()

    fun projects(auth: AuthRepository, uid: String): ProjectsApi =
        backend(Backend.PROJECTS, auth, uid).create(ProjectsApi::class.java)

    fun tasks(auth: AuthRepository, uid: String): TasksApi =
        backend(Backend.TASKS, auth, uid).create(TasksApi::class.java)

    fun workspace(auth: AuthRepository, uid: String): WorkspaceApi =
        backend(Backend.PROJECTS, auth, uid).create(WorkspaceApi::class.java)

    internal fun backend(backend: Backend, auth: AuthRepository, uid: String): Retrofit =
        routed(auth, uid, { cl.duoc.deepsource.data.firebase.FirebasePlatform.backendUrl(backend) }, backend)

    internal fun routed(auth: AuthRepository, uid: String, destination: () -> okhttp3.HttpUrl?,
                        backend: Backend, transport: OkHttpClient = http): Retrofit {
        val base = "https://deepsource.invalid/"
        val secured = secureClient(transport, backend.name.lowercase()) { request ->
            if (request.url.host != "deepsource.invalid" || !request.url.encodedPath.startsWith("/api/v1/")) {
                throw java.io.IOException("Invalid API route")
            }
            val target = destination() ?: throw java.io.IOException("No authorized endpoint")
            val url = request.url.newBuilder().scheme(target.scheme).host(target.host).port(target.port).build()
            val signed = authorize(request.newBuilder().url(url), auth, uid)
            if (destination() != target) throw java.io.IOException("Endpoint changed before dispatch")
            signed
        }
        return Retrofit.Builder().baseUrl(base).client(secured).addConverterFactory(GsonConverterFactory.create()).build()
    }

    private fun secureClient(transport: OkHttpClient, service: String,
                             prepare: (okhttp3.Request) -> okhttp3.Request): OkHttpClient =
        transport.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(6, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val response = chain.proceed(prepare(chain.request()))
                if (response.code in 300..399) {
                    response.close()
                    throw java.io.IOException("Unexpected redirect from backend")
                }
                if (response.headers.values("X-DeepSource-Service") != listOf(service)) {
                    response.close()
                    throw java.io.IOException("Backend response not recognized")
                }
                response
            }.build()

    private fun authorize(request: okhttp3.Request.Builder, auth: AuthRepository, uid: String): okhttp3.Request {
        request.header("Authorization", "Bearer " + auth.token(uid))
        cl.duoc.deepsource.data.firebase.FirebasePlatform.appCheckToken()
            ?.takeIf(String::isNotBlank)?.let { request.header("X-Firebase-AppCheck", it) }
        return request.build()
    }
    val holidays by lazy { retrofit("https://nagerholidays.com/").create(HolidaysApi::class.java) }
}
