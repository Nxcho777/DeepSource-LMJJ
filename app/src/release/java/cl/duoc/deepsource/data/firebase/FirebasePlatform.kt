package cl.duoc.deepsource.data.firebase

import android.content.Context
import android.os.SystemClock
import cl.duoc.deepsource.BuildConfig
import cl.duoc.deepsource.data.auth.AuthRepository
import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.remote.Backend
import cl.duoc.deepsource.data.remote.EndpointLease
import cl.duoc.deepsource.data.remote.EndpointRevision
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.firebase.remoteconfig.FirebaseRemoteConfig
import com.google.firebase.remoteconfig.ConfigUpdate
import com.google.firebase.remoteconfig.ConfigUpdateListener
import com.google.firebase.remoteconfig.FirebaseRemoteConfigException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

internal object FirebasePlatform {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var appCheck: FirebaseAppCheck? = null
    @Volatile private var remoteConfig: FirebaseRemoteConfig? = null
    @Volatile private var endpointLease: EndpointLease? = null
    private val configLock = Mutex()
    private val nextFetch = AtomicLong()
    internal var devices: PushSession? = null
        private set

    fun initialize(context: Context) {
        val project = BuildConfig.AUTH_PROJECT
        val appId = BuildConfig.AUTH_APP_ID
        val apiKey = BuildConfig.AUTH_API_KEY
        if (project.isBlank() || appId.isBlank() || apiKey.isBlank()) return

        val sender = appId.split(':').getOrNull(1) ?: return
        val options = FirebaseOptions.Builder().setProjectId(project).setApplicationId(appId)
            .setApiKey(apiKey).setGcmSenderId(sender).build()
        val app = FirebaseApp.initializeApp(context, options)
        appCheck = FirebaseAppCheck.getInstance(app).also {
            it.installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance())
        }
        if (BuildConfig.CRASHLYTICS_READY) {
            FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(BuildConfig.CRASHLYTICS_OPT_IN)
        }
        val preferences = context.getSharedPreferences("backend_endpoint_revision", Context.MODE_PRIVATE)
        endpointLease = EndpointLease(project, EndpointLease.decodeKey(BuildConfig.ENDPOINT_VERIFY_KEY),
            recordRevision = { revision ->
                preferences.edit().putLong("issued", revision.issuedAt).putString("statement", revision.statement)
                    .putBoolean("expired", revision.expired).commit()
            }, initialRevision = preferences.getString("statement", null)?.let {
                EndpointRevision(preferences.getLong("issued", 0), it, preferences.getBoolean("expired", false))
            }, elapsed = SystemClock::elapsedRealtime,
            cloudRunEndpoints = BuildConfig.CLOUD_RUN_PROJECTS_URL to BuildConfig.CLOUD_RUN_TASKS_URL)
        remoteConfig = FirebaseRemoteConfig.getInstance().also { config ->
            scope.launch {
                try {
                    config.setDefaultsAsync(mapOf(RemoteSettings.KEY to RemoteSettings.DEFAULT_SECONDS)).await()
                    config.ensureInitialized().await()
                    configLock.withLock { applyEndpoints(config) }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // Requests remain local until a verified lease is available.
                }
                config.addOnConfigUpdateListener(object : ConfigUpdateListener {
                    override fun onUpdate(configUpdate: ConfigUpdate) {
                        scope.launch { activateConfig(config) }
                    }

                    override fun onError(error: FirebaseRemoteConfigException) = Unit
                })
                refreshConfig(config)
            }
        }
        devices = PushSession(context.applicationContext, scope)
        scope.launch {
            val auth = FirebaseAuthRepository.get(context)
            auth.session.collect { state ->
                if (state != Session.Loading) devices?.observe((state as? Session.Verified)?.user?.id)
            }
        }
    }

    private suspend fun activateConfig(config: FirebaseRemoteConfig) = configLock.withLock {
        try {
            config.activate().await()
            applyEndpoints(config)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Activation failed. No new destination was adopted.
        }
    }

    private fun applyEndpoints(config: FirebaseRemoteConfig) {
        endpointLease?.update(config.getString("projects_base_url"), config.getString("tasks_base_url"),
            config.getString("backend_endpoint_lease"))
    }

    fun backendUrl(backend: Backend): okhttp3.HttpUrl? {
        val target = endpointLease?.url(backend)
        if (target == null) remoteConfig?.let(::refreshConfig)
        return target
    }

    private fun refreshConfig(config: FirebaseRemoteConfig) {
        val now = SystemClock.elapsedRealtime()
        val due = nextFetch.get()
        if (now < due || !nextFetch.compareAndSet(due, now + 300_000L)) return
        scope.launch {
            try {
                config.fetch(300).await()
                activateConfig(config)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // The listener can still activate an update and local work can continue.
            }
        }
    }

    fun appCheckToken(): String? {
        val client = appCheck ?: return null
        return runBlocking {
            try {
                withTimeoutOrNull(2_000) { client.getAppCheckToken(false).await().token }
            } catch (_: com.google.firebase.FirebaseException) {
                null
            }
        }
    }

    fun refreshIntervalMillis(): Long =
        RemoteSettings.intervalMillis(remoteConfig?.getLong(RemoteSettings.KEY) ?: RemoteSettings.DEFAULT_SECONDS)

    fun refreshSubscription(auth: AuthRepository, uid: String) { devices?.refresh(auth, uid) }
    suspend fun clearSubscription(auth: AuthRepository) { devices?.logout(auth) }
}
