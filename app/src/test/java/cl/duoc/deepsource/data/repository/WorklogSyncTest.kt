package cl.duoc.deepsource.data.repository

import androidx.room.Room
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.remote.*
import cl.duoc.deepsource.domain.model.RegistrationDates
import cl.duoc.deepsource.domain.model.SyncState
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.UserRole
import cl.duoc.deepsource.ui.viewmodel.WorkspaceUiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class WorklogSyncTest {
    private val uid = "first-user"
    private val account = User(uid, "Cuenta", "test@example.test", UserRole.COLLABORATOR)
    private val projectId = "shared-project"
    private val taskId = "shared-task"
    private val date = RegistrationDates().earliest.toString()
    private lateinit var db: DeepSourceDatabase
    private lateinit var local: DeepSourceRepository
    private lateinit var remote: FakeRemote
    private lateinit var sync: WorklogSync
    private lateinit var catalog: CatalogRepository

    @Before fun start() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), DeepSourceDatabase::class.java).build()
        local = DeepSourceRepository(db, account)
        remote = FakeRemote()
        sync = WorklogSync(db, remote, uid)
        catalog = CatalogRepository(db, remote, remote, sync)
    }

    @After fun stop() { db.close() }

    @Test fun offlineThenLostResponseStillAppliesOnlyOneEntry() = runBlocking {
        catalog.refresh()
        remote.offline = true
        val entry = local.addTimeEntry(projectId, uid, 45, date, "Offline", taskId)
        assertEquals(SyncState.PENDING, entry.syncState)
        assertEquals(45, projectMinutes())
        assertTrue(runCatching { catalog.refresh() }.exceptionOrNull() is IOException)
        assertTrue(remote.rows.isEmpty())
        remote.offline = false
        remote.loseResponse = true
        assertTrue(runCatching { catalog.refresh() }.exceptionOrNull() is IOException)
        assertEquals(45, remote.project().registeredMinutes)
        assertEquals(SyncState.PENDING, local.observeTimeEntries().first().single().syncState)
        catalog.refresh()
        catalog.refresh()
        assertEquals(2, remote.attempts)
        assertEquals(1, remote.rows.size)
        assertEquals(45, projectMinutes())
        assertEquals(SyncState.SYNCED, local.observeTimeEntries().first().single().syncState)
        assertEquals(0, db.dao().pendingEntries(uid).size)
    }

    @Test fun accessRemovalPurgesCatalogOwnEntriesAndRemoteTeamHistory() = runBlocking {
        remote.rows["team"] = TimeEntryDto("team", projectId, taskId, "another-user", 30, date, "Private")
        catalog.refresh()
        val pending = local.addTimeEntry(projectId, uid, 10, date, "Provisional", taskId)
        assertNull(db.dao().getUser("another-user"))
        assertEquals(listOf("team"), sync.teamHistory.value[projectId]?.map { it.id })
        assertEquals(listOf(pending.id), local.observeTimeEntries().first().map { it.id })
        val state = WorkspaceUiState(timeEntries = local.observeTimeEntries().first(), teamHistory = sync.teamHistory.value)
        assertEquals(1, state.pendingCount)
        assertEquals(0, state.rejectedCount)
        assertEquals(2, state.historyFor(projectId).size)
        remote.allowed = false
        catalog.refresh()
        assertTrue(sync.teamHistory.value.isEmpty())
        assertNull(db.dao().getCachedProject(projectId))
        assertTrue(db.dao().getCatalogTasks().isEmpty())
        assertTrue(db.dao().pendingEntries(uid).isEmpty())
        assertNull(db.dao().getUser("another-user"))
        assertEquals(0, remote.attempts)
    }

    @Test fun rejectionRemovesProvisionalMinutesAndIsNeverRetried() = runBlocking {
        catalog.refresh()
        val created = local.addTimeEntry(projectId, uid, 40, date, "Proyecto cambió", taskId)
        assertEquals(40, projectMinutes())
        remote.reject = true
        catalog.refresh()
        val entry = local.observeTimeEntries().first().single()
        assertEquals(created.id, entry.id)
        assertEquals(SyncState.REJECTED, entry.syncState)
        assertEquals(0, projectMinutes())
        assertEquals(1, WorkspaceUiState(timeEntries = listOf(entry)).rejectedCount)
        catalog.refresh()
        assertEquals(1, remote.attempts)
    }

    @Test fun worklogNotFoundAfterListingRemovesRevokedProject() = runBlocking {
        catalog.refresh()
        remote.disappears = true
        catalog.refresh()
        assertNull(db.dao().getCachedProject(projectId))
        assertTrue(sync.teamHistory.value.isEmpty())
    }

    @Test fun temporaryUploadLimitKeepsLocalTotalAndRetriesWithoutDuplicatingMinutes() = runBlocking {
        catalog.refresh()
        val entry = local.addTimeEntry(projectId, uid, 25, date, "Pendiente", taskId)
        remote.uploadStatus = 429
        val failure = runCatching { catalog.refresh() }.exceptionOrNull() as HttpException
        assertEquals(429, failure.code())
        assertEquals(25, projectMinutes())
        assertEquals(SyncState.PENDING, local.observeTimeEntries().first().single().syncState)
        assertTrue(remote.rows.isEmpty())
        remote.uploadStatus = null
        catalog.refresh()
        assertEquals(entry.id, remote.rows.values.single().id)
        assertEquals(25, projectMinutes())
        assertEquals(SyncState.SYNCED, local.observeTimeEntries().first().single().syncState)
    }

    @Test fun permissionLossIsAppliedEvenIfLaterPartsOfTheRefreshFail() = runBlocking {
        remote.rows["team"] = TimeEntryDto("team", projectId, taskId, "another-user", 30, date, "Detalle")
        catalog.refresh()
        local.addTimeEntry(projectId, uid, 10, date, "Pendiente", taskId)
        remote.allowed = false
        remote.tasksOffline = true
        assertTrue(runCatching { catalog.refresh() }.exceptionOrNull() is IOException)
        assertNull(db.dao().getCachedProject(projectId))
        assertTrue(sync.teamHistory.value.isEmpty())
        assertTrue(db.dao().pendingEntries(uid).isEmpty())
        assertEquals(0, remote.attempts)
    }

    @Test fun profileIsCentralAndMustMatchTheCurrentAccount() = runBlocking {
        catalog.refresh()
        assertEquals("Cuenta remota", local.getUser(uid)?.name)
        val renamed = sync.rename("Nuevo nombre")
        assertEquals("Nuevo nombre", renamed.name)
        assertEquals(renamed, local.getUser(uid))
        remote.name = "Nombre desde segundo dispositivo"
        assertEquals(remote.name, sync.refreshProfile().name)
        remote.profileUid = "another-user"
        assertTrue(runCatching { sync.refreshProfile() }.isFailure)
        assertNull(db.dao().getUser("another-user"))
        sync.dropHistory()
        assertTrue(sync.teamHistory.value.isEmpty())
    }

    private suspend fun projectMinutes() = local.getProjects().single().registeredMinutes

    private inner class FakeRemote : ProjectsApi, TasksApi, WorkspaceApi {
        var attempts = 0
        var allowed = true
        var offline = false
        var loseResponse = false
        var reject = false
        var uploadStatus: Int? = null
        var tasksOffline = false
        var disappears = false
        var profileUid = uid
        var name = "Cuenta remota"
        val rows = linkedMapOf<String, TimeEntryDto>()
        val task = TaskDto(taskId, projectId, "Tarea", "Descripción", 60)

        fun project() = ProjectDto(projectId, "Proyecto", "Detalle", "Cliente", 120, 0, false,
            registeredMinutes = rows.values.sumOf { it.minutes })

        override suspend fun list(includeArchived: Boolean) = if (allowed) listOf(project()) else emptyList()
        override suspend fun listAll(includeArchived: Boolean): List<TaskDto> {
            if (tasksOffline) throw IOException("tasks unavailable")
            return if (allowed) listOf(task) else emptyList()
        }
        override suspend fun list(projectId: String, includeArchived: Boolean) =
            listAll(includeArchived).filter { it.projectId == projectId }
        override suspend fun get(id: String) = project()
        override suspend fun get(projectId: String, id: String) = task
        override suspend fun create(project: ProjectDto) = error("not used")
        override suspend fun createWithTasks(request: CreateProjectWithTasks) = error("not used")
        override suspend fun create(projectId: String, task: TaskDto) = error("not used")
        override suspend fun update(id: String, project: ProjectDto) = error("not used")
        override suspend fun update(projectId: String, id: String, task: TaskDto) = error("not used")
        override suspend fun delete(id: String) = error("not used")
        override suspend fun delete(projectId: String, id: String) = error("not used")

        override suspend fun worklog(projectId: String): WorklogDto {
            if (disappears) httpError(404)
            return WorklogDto(project(), rows.values.toList())
        }

        override suspend fun upload(projectId: String, id: String, entry: TimeUpload): TimeEntryDto {
            if (offline) throw IOException("offline")
            attempts++
            uploadStatus?.let { httpError(it) }
            if (reject) httpError(409)
            val saved = rows.getOrPut(id) { TimeEntryDto(id, projectId, entry.taskId, uid, entry.minutes, entry.date, entry.note) }
            if (loseResponse) {
                loseResponse = false
                throw IOException("ack lost")
            }
            return saved
        }

        override suspend fun profile() = ProfileDto(profileUid, name, account.email, account.role)
        override suspend fun rename(request: ProfileUpdate): ProfileDto {
            name = request.name
            return profile()
        }
        private fun httpError(code: Int): Nothing = throw HttpException(Response.error<Unit>(code, "".toResponseBody()))
    }
}
