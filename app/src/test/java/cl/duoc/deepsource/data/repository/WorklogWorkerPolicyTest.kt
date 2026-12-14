package cl.duoc.deepsource.data.repository

import androidx.work.ListenableWorker.Result
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.domain.model.User
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

class WorklogWorkerPolicyTest {
    private val owner = User("owner", "Cuenta", "owner@example.test")
    private val session = Session.Verified(owner)

    @Test
    fun onlyTheVerifiedOwnerCanUploadTheQueue() = runBlocking {
        for (candidate in listOf(Session.SignedOut, Session.Unverified(owner.email), Session.Verified(owner.copy(id = "other")))) {
            assertEquals(Result.success(), runWorklog(owner.id, { candidate }) { fail("Queue belongs to a different account"); Result.failure() })
        }
        assertEquals(Result.retry(), runWorklog(owner.id, { null }) { Result.failure() })
        assertEquals(Result.success(), runWorklog(owner.id, { session }) { user ->
            assertEquals(owner, user)
            Result.success()
        })
        assertEquals(Result.failure(), runWorklog(owner.id, { session }) { Result.failure() })
    }

    @Test
    fun temporaryFailuresRetryAndDeniedSessionsDoNotTransmitAgain() = runBlocking {
        assertEquals(Result.retry(), runWorklog(owner.id, { session }) { throw IOException("offline") })
        val expectations = mapOf(401 to Result.success(), 403 to Result.success(), 429 to Result.retry(),
            503 to Result.retry(), 400 to Result.failure())
        for ((status, result) in expectations) {
            assertEquals(result, runWorklog(owner.id, { session }) {
                throw HttpException(Response.error<Unit>(status, "sensitive response".toResponseBody()))
            })
        }
        val cancellation = CancellationException()
        assertSame(cancellation, runCatching { runWorklog(owner.id, { session }) { throw cancellation } }.exceptionOrNull())
    }
}
