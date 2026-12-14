package cl.duoc.deepsource.data.firebase

import android.content.Context
import cl.duoc.deepsource.BuildConfig
import cl.duoc.deepsource.data.auth.AuthRepository
import cl.duoc.deepsource.data.remote.Backend
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Local builds use only Auth and Firestore Emulator, without contacting Firebase services in production. */
internal object FirebasePlatform {
    fun initialize(context: Context) = Unit
    fun appCheckToken(): String? = null
    fun backendUrl(backend: Backend) = when (backend) {
        Backend.PROJECTS -> BuildConfig.PROJECTS_URL
        Backend.TASKS -> BuildConfig.TASKS_URL
    }.toHttpUrl()
    fun refreshIntervalMillis(): Long = RemoteSettings.intervalMillis(RemoteSettings.DEFAULT_SECONDS)
    fun refreshSubscription(auth: AuthRepository, uid: String) = Unit
    suspend fun clearSubscription(auth: AuthRepository) = Unit
}
