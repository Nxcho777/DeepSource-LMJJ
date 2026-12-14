package cl.duoc.deepsource.data.firebase

import cl.duoc.deepsource.data.auth.AuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.domain.model.User
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FirebasePolicyTest {
    @Test
    fun emulatorBuildDoesNotUseProductionAttestationOrMessaging() = runBlocking {
        val auth = object : AuthRepository {
            override val session: StateFlow<Session> get() = error("The debug provider must not inspect credentials")
            override suspend fun signIn(email: String, password: String): Unit = error("Unexpected sign-in")
            override suspend fun register(name: String, email: String, password: String): Unit = error("Unexpected registration")
            override suspend fun sendReset(email: String): Unit = error("Unexpected reset")
            override suspend fun sendVerification(): Unit = error("Unexpected verification")
            override suspend fun refresh(): Unit = error("Unexpected refresh")
            override suspend fun rename(name: String): User = error("Unexpected rename")
            override fun signOut(): Unit = error("Unexpected sign-out")
            override fun token(uid: String): String = error("Unexpected token request")
        }
        assertNull(FirebasePlatform.appCheckToken())
        assertEquals(30_000L, FirebasePlatform.refreshIntervalMillis())
        FirebasePlatform.refreshSubscription(auth, "isolated")
        FirebasePlatform.clearSubscription(auth)
    }

    @Test
    fun remoteValuesOnlyTuneTheRefreshIntervalWithinLocalBounds() {
        assertEquals(30_000L, RemoteSettings.intervalMillis(0))
        assertEquals(30_000L, RemoteSettings.intervalMillis(29))
        assertEquals(45_000L, RemoteSettings.intervalMillis(45))
        assertEquals(300_000L, RemoteSettings.intervalMillis(300))
        assertEquals(30_000L, RemoteSettings.intervalMillis(Long.MAX_VALUE))
    }

    @Test
    fun dataMessagesRequireARecognizedEventAndTheActiveBinding() {
        assertNull(PushNotice.authorized("assignment", "old", "active"))
        assertNull(PushNotice.authorized("assignment", "old", null))
        assertNull(PushNotice.authorized("assignment", "", ""))
        assertNull(PushNotice.authorized("unknown", "active", "active"))
        assertEquals(PushNotice.ASSIGNMENT, PushNotice.authorized("assignment", "active", "active"))
        assertEquals(PushNotice.CATALOG, PushNotice.authorized("catalog", "active", "active"))
    }
}
