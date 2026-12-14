package cl.duoc.deepsource.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cl.duoc.deepsource.BuildConfig
import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.local.DeepSourceDatabase
import cl.duoc.deepsource.domain.model.UserRole
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AuthEmulatorTest {
    @Test
    fun realRegistrationVerificationProfileAndLogout() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("deepSourceLive") == "true")
        val context = instrumentation.targetContext
        val auth = FirebaseAuthRepository.get(context)
        val email = "android-" + UUID.randomUUID() + "@example.test"
        val password = "Phase1-" + UUID.randomUUID() + "-Aa1"
        val emulator = "http://${BuildConfig.AUTH_EMULATOR_HOST}:9099"
        val client = OkHttpClient()
        auth.signOut()
        try {
            auth.register("Cuenta Android", email, password)
            assertEquals(Session.Unverified(email), auth.session.value)
            val codes = client.newCall(Request.Builder()
                .url("$emulator/emulator/v1/projects/demo-deepsource/oobCodes")
                .header("Authorization", "Bearer owner").build()).execute().use { response ->
                assertTrue(response.isSuccessful)
                JSONObject(checkNotNull(response.body).string()).getJSONArray("oobCodes")
            }
            val code = (0 until codes.length()).map(codes::getJSONObject)
                .last { it.getString("email") == email && it.getString("requestType") == "VERIFY_EMAIL" }
                .getString("oobCode")
            client.newCall(Request.Builder()
                .url("$emulator/identitytoolkit.googleapis.com/v1/accounts:update?key=emulator-key")
                .post(JSONObject().put("oobCode", code).toString().toRequestBody("application/json".toMediaType()))
                .build()).execute().use { assertTrue(it.isSuccessful) }
            auth.refresh()
            val user = (auth.session.value as Session.Verified).user
            assertEquals(UserRole.COLLABORATOR, user.role)
            assertEquals(email, user.email)
            val renamed = auth.rename("Perfil Android actualizado")
            assertEquals("Perfil Android actualizado", renamed.name)
            val first = DeepSourceDatabase.forAccount(context, user.id)
            val second = DeepSourceDatabase.forAccount(context, "other-" + user.id)
            DeepSourceRepository(first, user).setAccount(renamed)
            assertNotNull(first.dao().getUser(user.id))
            assertNull(second.dao().getUser(user.id))
            auth.signOut()
            auth.signIn(email, password)
            assertEquals(renamed, (auth.session.value as Session.Verified).user)
        } finally {
            auth.signOut()
        }
        assertEquals(Session.SignedOut, auth.session.value)
    }
}
