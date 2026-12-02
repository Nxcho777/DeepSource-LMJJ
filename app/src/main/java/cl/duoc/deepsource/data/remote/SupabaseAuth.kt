package cl.duoc.deepsource.data.remote

import cl.duoc.deepsource.BuildConfig
import com.google.gson.annotations.SerializedName
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

class SupabaseAuthUser(
    val id: String,
    val email: String,
    @SerializedName("user_metadata") val metadata: SupabaseUserMetadata? = null
)
class SupabaseUserMetadata(
    @SerializedName("display_name") val displayName: String?
)

class SupabaseAuthSession(
    @SerializedName("access_token") val accessToken: String,
    val user: SupabaseAuthUser
)

private class SupabaseCredentials(val email: String, val password: String)

private interface SupabaseAuthApi {
    @POST("auth/v1/token?grant_type=password")
    suspend fun signIn(
        @Header("apikey") publicKey: String,
        @Body credentials: SupabaseCredentials
    ): SupabaseAuthSession
}

object SupabaseAuth {
    private val api by lazy {
        check(BuildConfig.SUPABASE_AUTH_URL.startsWith("https://")) {
            "Configura la URL HTTPS de Supabase Auth."
        }
        check(BuildConfig.SUPABASE_PUBLIC_KEY.startsWith("sb_publishable_")) {
            "Configura la clave pública de Supabase."
        }

        NetworkClients.retrofit(BuildConfig.SUPABASE_AUTH_URL)
            .create(SupabaseAuthApi::class.java)
    }

    suspend fun signIn(email: String, password: String): SupabaseAuthSession =
        api.signIn(BuildConfig.SUPABASE_PUBLIC_KEY, SupabaseCredentials(email, password))
}