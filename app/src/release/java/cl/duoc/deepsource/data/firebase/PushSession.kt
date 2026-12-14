package cl.duoc.deepsource.data.firebase

import android.content.Context
import cl.duoc.deepsource.data.auth.AuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.remote.NetworkClients
import cl.duoc.deepsource.data.remote.Backend
import cl.duoc.deepsource.notification.NotificationPermissionStore
import com.google.firebase.messaging.FirebaseMessaging
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.PUT

internal class PushSession(private val context: Context, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("push_installation", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private var blockedUid: String? = null

    @Synchronized
    fun observe(uid: String?) {
        if (blockedUid != uid) blockedUid = null
        if (prefs.getString("uid", null) != uid) clearBinding()
    }

    @Synchronized
    fun activeBinding(uid: String): String? =
        prefs.getString("binding", null).takeIf { prefs.getString("uid", null) == uid && blockedUid != uid }

    fun refresh(auth: AuthRepository, uid: String, newToken: String? = null) {
        scope.launch {
            lock.withLock {
                refreshLocked(auth, uid, newToken)
            }
        }
    }

    private suspend fun refreshLocked(auth: AuthRepository, uid: String, newToken: String?) {
        try {
            if (verifiedUid(auth) != uid) return
            val api = api(auth, uid)
            if (!NotificationPermissionStore(context, uid).notificationsEnabled() ||
                !androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                currentRegistration(uid)?.let { revoke(api, it) }
                return
            }
            if (newToken == null && nextAttempt > System.currentTimeMillis() && activeBinding(uid) != null) return
            val registration = prepare(uid) ?: return
            val token = newToken ?: withTimeoutOrNull(8_000) { FirebaseMessaging.getInstance().token.await() }
                ?: return
            if (verifiedUid(auth) == uid && activeBinding(uid) == registration.binding) {
                api.bind(registration.copy(token = token))
                nextAttempt = System.currentTimeMillis() + TimeUnit.HOURS.toMillis(24)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // The next foreground cycle retries. No payload or token reaches app logs.
        }
    }

    suspend fun logout(auth: AuthRepository) {
        val uid = verifiedUid(auth) ?: return
        val registration = synchronized(this) {
            val saved = currentRegistration(uid)
            blockedUid = uid
            clearBinding()
            saved
        } ?: return
        try {
            withTimeoutOrNull(750) { api(auth, uid).remove(registration) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Data-only messages addressed to the prior binding are ignored on this device.
        }
    }

    private suspend fun revoke(api: PushApi, registration: PushRegistration) {
        synchronized(this) {
            if (prefs.getString("binding", null) == registration.binding) clearBinding()
        }
        api.remove(registration)
    }

    @Synchronized
    private fun prepare(uid: String): PushRegistration? {
        if (blockedUid == uid) return null
        currentRegistration(uid)?.let { return it }
        val key = prefs.getString("key", null) ?: randomHex(32)
        val binding = randomHex(16)
        if (!prefs.edit().putString("key", key).putString("uid", uid).putString("binding", binding).commit()) return null
        return PushRegistration(key, binding)
    }

    @Synchronized
    private fun currentRegistration(uid: String): PushRegistration? {
        val binding = activeBinding(uid) ?: return null
        val key = prefs.getString("key", null) ?: return null
        return PushRegistration(key, binding)
    }

    @Volatile private var nextAttempt = 0L

    private fun clearBinding() {
        prefs.edit().remove("uid").remove("binding").apply()
        nextAttempt = 0
        WorkspaceMessagingService.clear(context)
    }

    private fun api(auth: AuthRepository, uid: String): PushApi =
        NetworkClients.backend(Backend.PROJECTS, auth, uid).create(PushApi::class.java)

    private fun verifiedUid(auth: AuthRepository): String? = (auth.session.value as? Session.Verified)?.user?.id

    private fun randomHex(length: Int): String = ByteArray(length).also(SecureRandom()::nextBytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}

internal data class PushRegistration(val installationKey: String, val binding: String, val token: String? = null)

internal interface PushApi {
    @PUT("api/v1/accounts/me/push-installation")
    suspend fun bind(@Body body: PushRegistration)

    @POST("api/v1/accounts/me/push-installation/remove")
    suspend fun remove(@Body body: PushRegistration)
}
