package cl.duoc.deepsource.data.auth

import android.content.Context
import cl.duoc.deepsource.BuildConfig
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.UserRole
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.UserProfileChangeRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import com.google.android.gms.tasks.Tasks
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface Session {
    data object Loading : Session
    data object SignedOut : Session
    data object Unavailable : Session
    data class Unverified(val email: String) : Session
    data class Verified(val user: User) : Session
}

interface AuthRepository {
    val session: StateFlow<Session>
    suspend fun signIn(email: String, password: String)
    suspend fun register(name: String, email: String, password: String)
    suspend fun sendReset(email: String)
    suspend fun sendVerification()
    suspend fun refresh()
    suspend fun rename(name: String): User
    fun signOut()
    fun token(uid: String): String
}

class FirebaseAuthRepository private constructor(context: Context) : AuthRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val auth: FirebaseAuth? = if (BuildConfig.AUTH_PROJECT.isBlank() || BuildConfig.AUTH_APP_ID.isBlank()
        || BuildConfig.AUTH_API_KEY.isBlank()) null else {
        val options = FirebaseOptions.Builder().setProjectId(BuildConfig.AUTH_PROJECT)
            .setApplicationId(BuildConfig.AUTH_APP_ID).setApiKey(BuildConfig.AUTH_API_KEY).build()
        val app = FirebaseApp.initializeApp(context.applicationContext, options, "DeepSourceAuth")
        FirebaseAuth.getInstance(app).apply {
            if (BuildConfig.DEBUG) useEmulator(BuildConfig.AUTH_EMULATOR_HOST, 9099)
            setLanguageCode("es")
        }
    }
    private val state = MutableStateFlow<Session>(if (auth == null) Session.Unavailable else Session.Loading)
    override val session = state.asStateFlow()
    private val refreshLock = Mutex()

    init {
        auth?.addIdTokenListener(FirebaseAuth.IdTokenListener { client ->
            if (client.currentUser == null) state.value = Session.SignedOut
            else scope.launch {
                try {
                    publish(force = false)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // A transient network failure leaves a previously checked local session available.
                }
            }
        })
    }

    private fun requireAuth() = checkNotNull(auth) { "Firebase Authentication requiere configuración." }
    private fun current() = checkNotNull(requireAuth().currentUser) { "Inicia sesión primero." }

    override suspend fun signIn(email: String, password: String) {
        requireAuth().signInWithEmailAndPassword(email, password).await()
        publish(force = true)
    }

    override suspend fun register(name: String, email: String, password: String) {
        val user = checkNotNull(requireAuth().createUserWithEmailAndPassword(email, password).await().user)
        publish(force = false)
        user.updateProfile(UserProfileChangeRequest.Builder().setDisplayName(name).build()).await()
        user.sendEmailVerification().await()
    }

    override suspend fun sendReset(email: String) {
        requireAuth().sendPasswordResetEmail(email).await()
    }

    override suspend fun sendVerification() { current().sendEmailVerification().await() }

    override suspend fun refresh() { publish(force = true) }

    override suspend fun rename(name: String): User {
        val user = current()
        check((state.value as? Session.Verified)?.user?.id == user.uid) { "La sesión cambió." }
        user.updateProfile(UserProfileChangeRequest.Builder().setDisplayName(name).build()).await()
        publish(force = false)
        return checkNotNull((state.value as? Session.Verified)?.user).also { check(it.id == user.uid) }
    }

    override fun signOut() {
        auth?.signOut()
        state.value = if (auth == null) Session.Unavailable else Session.SignedOut
    }

    private suspend fun publish(force: Boolean) = refreshLock.withLock {
        val client = auth ?: return@withLock
        val user = client.currentUser ?: return@withLock
        try {
            if (force) user.reload().await()
            val next = if (!user.isEmailVerified) {
                Session.Unverified(user.email.orEmpty())
            } else {
                val token = user.getIdToken(force).await()
                if (token.claims["email_verified"] != true) {
                    Session.Unverified(user.email.orEmpty())
                } else {
                    val claim = token.claims["role"]
                    val role = if (claim == null) UserRole.COLLABORATOR else UserRole.valueOf(claim as String)
                    Session.Verified(User(user.uid, user.displayName.orEmpty(), user.email.orEmpty(), role))
                }
            }
            if (client.currentUser?.uid == user.uid) state.value = next
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (client.currentUser?.uid == user.uid) {
                if (error is FirebaseAuthInvalidUserException || error is IllegalArgumentException || error is ClassCastException) {
                    signOut()
                } else if (state.value == Session.Loading) {
                    state.value = Session.Unavailable
                }
            }
            throw error
        }
    }

    override fun token(uid: String): String {
        val user = auth?.currentUser?.takeIf { it.uid == uid }
            ?: throw IOException("La sesión cambió.")
        if ((state.value as? Session.Verified)?.user?.id != uid) throw IOException("La sesión no está verificada.")
        return try {
            val token = Tasks.await(user.getIdToken(false), 5, TimeUnit.SECONDS).token
            if (auth.currentUser?.uid != uid) throw IOException("La sesión cambió.")
            token ?: throw IOException("No se pudo obtener la sesión.")
        } catch (error: Exception) {
            throw IOException("No se pudo obtener la sesión.", error)
        }
    }

    companion object {
        @Volatile private var instance: FirebaseAuthRepository? = null
        fun get(context: Context): FirebaseAuthRepository = instance ?: synchronized(this) {
            instance ?: FirebaseAuthRepository(context).also { instance = it }
        }
    }
}
