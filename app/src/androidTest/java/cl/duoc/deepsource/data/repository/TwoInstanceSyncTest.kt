package cl.duoc.deepsource.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.remote.NetworkClients
import cl.duoc.deepsource.data.remote.TimeEntryDto
import cl.duoc.deepsource.data.remote.TimeUpload
import cl.duoc.deepsource.data.remote.WorkspaceApi
import cl.duoc.deepsource.domain.model.RegistrationDates
import cl.duoc.deepsource.domain.model.SyncState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class TwoInstanceSyncTest {
    @Test
    fun connectedWorkerFlushesTheDurableRoomQueue() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("deepSourceLive") == "true")
        val context = instrumentation.targetContext
        val auth = FirebaseAuthRepository.get(context)
        val account = liveAdmin(auth)
        val database = DeepSourceDatabase.forAccount(context, account.id)
        val worklog = checkNotNull(NetworkClients.workspace(auth, account.id))
        val projects = checkNotNull(NetworkClients.projects(auth, account.id))
        val tasks = checkNotNull(NetworkClients.tasks(auth, account.id))
        val local = DeepSourceRepository(database, account)
        val catalog = CatalogRepository(database, projects, tasks, WorklogSync(database, worklog, account.id))
        local.setAccount(account)
        val project = catalog.saveProject(account.id, null, "Cola Android", "Pruebas", "WorkManager", 2, 0)
        val task = local.getTasks(project.id).single()
        try {
            val entry = local.addTimeEntry(project.id, account.id, 25, RegistrationDates().earliest.toString(), "Cola", task.id)
            assertEquals(SyncState.PENDING, entry.syncState)
            WorklogWorker.schedule(context, account.id)
            kotlinx.coroutines.withTimeout(80_000) {
                local.observeTimeEntries().first { records -> records.any { it.id == entry.id && it.syncState == SyncState.SYNCED } }
            }
            assertEquals(25, worklog.worklog(project.id).project.registeredMinutes)
            assertEquals(1, worklog.worklog(project.id).entries.size)
        } finally {
            catalog.deleteProject(account.id, project.id)
            auth.signOut()
        }
    }

    @Test
    fun offlineAndLostAcknowledgmentSynchronizeExactlyOnceBetweenIndependentCaches() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("deepSourceLive") == "true")
        val context = instrumentation.targetContext
        val auth = FirebaseAuthRepository.get(context)
        val account = liveAdmin(auth)
        val firstDb = Room.inMemoryDatabaseBuilder(context, DeepSourceDatabase::class.java).build()
        val secondDb = Room.inMemoryDatabaseBuilder(context, DeepSourceDatabase::class.java).build()
        val firstApi = checkNotNull(NetworkClients.workspace(auth, account.id))
        val secondApi = checkNotNull(NetworkClients.workspace(auth, account.id))
        val secondProjects = checkNotNull(NetworkClients.projects(auth, account.id))
        var noNetwork = false
        var loseAcknowledgment = false
        val faultedApi = object : WorkspaceApi by firstApi {
            override suspend fun upload(projectId: String, id: String, entry: TimeUpload): TimeEntryDto {
                if (noNetwork) throw IOException("offline")
                val answer = firstApi.upload(projectId, id, entry)
                if (loseAcknowledgment) {
                    loseAcknowledgment = false
                    throw IOException("ack lost")
                }
                return answer
            }
        }
        val firstSync = WorklogSync(firstDb, faultedApi, account.id)
        val secondSync = WorklogSync(secondDb, secondApi, account.id)
        val firstCatalog = CatalogRepository(firstDb, checkNotNull(NetworkClients.projects(auth, account.id)),
            checkNotNull(NetworkClients.tasks(auth, account.id)), firstSync)
        val secondCatalog = CatalogRepository(secondDb, secondProjects,
            checkNotNull(NetworkClients.tasks(auth, account.id)), secondSync)
        val first = DeepSourceRepository(firstDb, account)
        val second = DeepSourceRepository(secondDb, account)
        try {
            first.setAccount(account)
            val project = firstCatalog.saveProject(account.id, null, "Sincronización Android", "Pruebas", "Dos instancias", 2, 0)
            firstCatalog.refresh()
            secondCatalog.refresh()
            val task = first.getTasks(project.id).single()
            val day = RegistrationDates().earliest.toString()
            noNetwork = true
            val entry = first.addTimeEntry(project.id, account.id, 60, day, "Registro offline", task.id)
            assertEquals(SyncState.PENDING, entry.syncState)
            assertEquals(60, first.getProjects().single { it.id == project.id }.registeredMinutes)
            assertTrue(runCatching { firstCatalog.refresh() }.exceptionOrNull() is IOException)
            assertEquals(0, secondApi.worklog(project.id).project.registeredMinutes)
            assertTrue(second.observeTimeEntries().first().none { it.id == entry.id })
            noNetwork = false
            loseAcknowledgment = true
            assertTrue(runCatching { firstCatalog.refresh() }.exceptionOrNull() is IOException)
            secondCatalog.refresh()
            assertEquals(SyncState.SYNCED, second.observeTimeEntries().first().single { it.id == entry.id }.syncState)
            assertEquals(60, second.getProjects().single { it.id == project.id }.registeredMinutes)
            firstCatalog.refresh()
            firstCatalog.refresh()
            assertEquals(60, first.getProjects().single { it.id == project.id }.registeredMinutes)
            assertEquals(SyncState.SYNCED, first.observeTimeEntries().first().single { it.id == entry.id }.syncState)
            assertEquals(listOf(entry.id), secondApi.worklog(project.id).entries.map { it.id })
            firstSync.rename("Perfil compartido Android")
            secondCatalog.refresh()
            assertEquals("Perfil compartido Android", second.getUser(account.id)?.name)
            firstCatalog.deleteTask(account.id, task)
            firstCatalog.deleteProject(account.id, project.id)
            secondCatalog.refresh()
            assertTrue(second.getProjects().single { it.id == project.id }.archived)
            assertEquals(entry.id, second.observeTimeEntries().first().single { it.projectId == project.id }.id)
        } finally {
            firstDb.close()
            secondDb.close()
            auth.signOut()
        }
    }
}
