package cl.duoc.deepsource.data.repository

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.data.remote.NetworkClients
import cl.duoc.deepsource.widget.DeepSourceWidgetProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import retrofit2.HttpException
import java.io.IOException
import androidx.work.ListenableWorker.Result
import cl.duoc.deepsource.domain.model.User

internal suspend fun runWorklog(
    uid: String, awaitSession: suspend () -> Session?, synchronize: suspend (User) -> Result
): Result {
    val session = awaitSession() ?: return Result.retry()
    val user = (session as? Session.Verified)?.user ?: return Result.success()
    if (user.id != uid) return Result.success()
    return try {
        synchronize(user)
    } catch (_: IOException) {
        Result.retry()
    } catch (error: HttpException) {
        when (error.code()) {
            401, 403 -> Result.success()
            in 500..599, 429 -> Result.retry()
            else -> Result.failure()
        }
    }
}

class WorklogWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val uid = inputData.getString(UID) ?: return Result.failure()
        val auth = FirebaseAuthRepository.get(applicationContext)
        return runWorklog(uid, awaitSession = {
            withTimeoutOrNull(8_000) { auth.session.first { it != Session.Loading } }
        }) { user ->
            val database = DeepSourceDatabase.forAccount(applicationContext, uid)
            val worklog = NetworkClients.workspace(auth, uid)
            val projects = NetworkClients.projects(auth, uid)
            val tasks = NetworkClients.tasks(auth, uid)
            CatalogRepository(database, projects, tasks, WorklogSync(database, worklog, uid)).refresh()
            DeepSourceWidgetProvider.reconcileCatalog(applicationContext, user, DeepSourceRepository(database, user))
            Result.success()
        }
    }

    companion object {
        private const val UID = "uid"

        fun schedule(context: Context, uid: String): Operation {
            val request = OneTimeWorkRequestBuilder<WorklogWorker>()
                .setInputData(workDataOf(UID to uid))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            val key = DeepSourceDatabase.accountDatabaseName(uid)
            return WorkManager.getInstance(context).enqueueUniqueWork("worklog-$key", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
