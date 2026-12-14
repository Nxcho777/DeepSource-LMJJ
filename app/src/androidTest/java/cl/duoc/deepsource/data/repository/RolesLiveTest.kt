package cl.duoc.deepsource.data.repository

import android.util.Base64
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.remote.NetworkClients
import cl.duoc.deepsource.data.remote.TaskDto
import cl.duoc.deepsource.data.remote.TimeUpload
import cl.duoc.deepsource.domain.model.ProjectStatistics
import cl.duoc.deepsource.domain.model.RegistrationDates
import cl.duoc.deepsource.domain.model.SyncState
import cl.duoc.deepsource.domain.model.UserRole
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.HttpException
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RolesLiveTest {
    @Test
    fun eachAccountReceivesItsAuthorizedCatalogAndHistoryOnAndroid() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("deepSourceLive") == "true")
        val encoded = checkNotNull(args.getString("eftRoleFixtures")) { "Generate the four local accounts with --android-roles." }
        val config = JSONObject(String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8))
        val fixtures = config.getJSONArray("fixtures")
        val assigned = config.getString("visibleProjectId")
        val hidden = config.getString("restrictedProjectId")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val auth = FirebaseAuthRepository.get(context)
        val records = mutableListOf<String>()
        val day = RegistrationDates().earliest.toString()

        assertEquals(UserRole.entries.map { it.name }, (0 until fixtures.length()).map { fixtures.getJSONObject(it).getString("role") })
        for (index in 0 until fixtures.length()) {
            val fixture = fixtures.getJSONObject(index)
            val email = fixture.getString("email")
            val role = UserRole.valueOf(fixture.getString("role"))
            auth.signOut()
            auth.signIn(email, config.getString("password"))
            val verified = withTimeout(8_000) {
                auth.session.first { it is Session.Verified && it.user.email == email } as Session.Verified
            }
            val account = verified.user
            assertEquals(role, account.role)
            val projects = checkNotNull(NetworkClients.projects(auth, account.id))
            val tasks = checkNotNull(NetworkClients.tasks(auth, account.id))
            val api = checkNotNull(NetworkClients.workspace(auth, account.id))

            val db = Room.inMemoryDatabaseBuilder(context, DeepSourceDatabase::class.java).build()
            try {
                val local = DeepSourceRepository(db, account)
                val sync = WorklogSync(db, api, account.id)
                val catalog = CatalogRepository(db, projects, tasks, sync)
                catalog.refresh()
                assertEquals(role, local.getUser(account.id)?.role)
                assertTrue(local.getProjects().any { it.id == assigned })
                assertEquals(role == UserRole.ADMIN, local.getProjects().any { it.id == hidden })
                if (role != UserRole.ADMIN) assertStatus(404) { projects.get(hidden) }
                assertTrue(local.observeTimeEntries().first().none { it.id in records })

                val draft = TaskDto(UUID.randomUUID().toString(), assigned, "Tarea verificación de rol", "", 60)
                if (role.canManageTasks) {
                    assertEquals(draft.id, tasks.create(assigned, draft).id)
                    tasks.delete(assigned, draft.id)
                } else {
                    assertStatus(403) { tasks.create(assigned, draft) }
                }
                val task = local.getTasks(assigned).first()
                if (role.canRegisterTime) {
                    val entry = local.addTimeEntry(assigned, account.id, 20, day, "", task.id)
                    assertEquals(SyncState.PENDING, entry.syncState)
                    catalog.refresh()
                    records += entry.id
                    val saved = local.observeTimeEntries().first().single { it.id == entry.id }
                    assertEquals(SyncState.SYNCED, saved.syncState)
                    assertEquals(account.id, saved.userId)
                } else {
                    assertStatus(403) { api.upload(assigned, UUID.randomUUID().toString(), TimeUpload(task.id, 20, day, "")) }
                }
                val history = api.worklog(assigned)
                assertEquals(records.size * 20, history.project.registeredMinutes)
                val project = local.getProjects().single { it.id == assigned }
                assertEquals(history.project.registeredMinutes, project.registeredMinutes)
                val stats = ProjectStatistics.calculate(project.totalMinutes, history.entries.map { it.toDomain() }, project.registeredMinutes.toLong())
                assertEquals(records.size * 20L, stats.registeredMinutes)
                assertEquals((project.progress * 100).toInt(), stats.percent)
                val expected = if (role == UserRole.COLLABORATOR) records.takeLast(1) else records
                assertEquals(expected.toSet(), history.entries.map { it.id }.toSet())
            } finally {
                db.close()
            }
            auth.signOut()
            assertEquals(Session.SignedOut, auth.session.value)
        }
    }

    private suspend fun assertStatus(expected: Int, request: suspend () -> Unit) {
        val error = runCatching { request() }.exceptionOrNull()
        assertTrue("Expected HTTP $expected, got ${error?.javaClass?.simpleName}", error is HttpException)
        assertEquals(expected, (error as HttpException).code())
    }
}
