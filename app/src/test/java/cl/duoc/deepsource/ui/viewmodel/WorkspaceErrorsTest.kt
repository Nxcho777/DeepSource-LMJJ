package cl.duoc.deepsource.ui.viewmodel

import java.io.IOException
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class WorkspaceErrorsTest {
    @Test
    fun feedbackDistinguishesConnectionAuthorizationAndStaleData() {
        assertTrue(catalogErrorMessage(IOException()).startsWith("Sin conexión"))
        assertTrue(profileErrorMessage(IOException()).startsWith("Sin conexión"))
        val expected = mapOf(400 to "formulario", 401 to "sesión", 403 to "permiso", 404 to "elemento",
            409 to "cambió", 429 to "solicitudes", 503 to "Vuelve a intentar")
        for ((status, fragment) in expected) {
            val error = HttpException(Response.error<Unit>(status, "private payload".toResponseBody()))
            assertTrue(catalogErrorMessage(error).contains(fragment))
            assertFalse(profileErrorMessage(error).contains("private payload"))
        }
        assertFalse(catalogErrorMessage(IllegalStateException("/private/path")).contains("/private/path"))
        assertFalse(profileErrorMessage(IllegalStateException("/private/path")).contains("/private/path"))
        assertTrue(registrationErrorMessage(IllegalArgumentException()).contains("fecha"))
        assertTrue(registrationErrorMessage(IllegalStateException()).contains("dispositivo"))
    }
}
