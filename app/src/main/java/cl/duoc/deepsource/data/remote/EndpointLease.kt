package cl.duoc.deepsource.data.remote

import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

internal enum class Backend { PROJECTS, TASKS }

internal data class EndpointRevision(val issuedAt: Long, val statement: String, val expired: Boolean = false)

/** The signing key is independent of both the Firebase editor account and the APK signing key. */
internal class EndpointLease(
    private val project: String,
    private val key: PublicKey?,
    private val now: () -> Long = System::currentTimeMillis,
    private val recordRevision: (EndpointRevision) -> Boolean = { true },
    initialRevision: EndpointRevision? = null,
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000 },
    private val cloudRunEndpoints: Pair<String, String>? = null
) {
    private data class Routes(val projects: HttpUrl, val tasks: HttpUrl, val expiresAt: Long)

    private var revision = initialRevision
    private var routes: Routes? = null
    private var elapsedDeadline: Long? = null

    @Synchronized
    fun update(projects: String, tasks: String, authorization: String) {
        activeRoutes()
        val routePair = verifiedRoutes(projects, tasks, authorization)
        routes = routePair
    }

    @Synchronized
    fun url(backend: Backend): HttpUrl? {
        val active = activeRoutes() ?: return null
        return when (backend) {
            Backend.PROJECTS -> active.projects
            Backend.TASKS -> active.tasks
        }
    }

    private fun activeRoutes(): Routes? {
        val active = routes ?: return null
        if (now() >= active.expiresAt || elapsed() >= checkNotNull(elapsedDeadline)) {
            routes = null
            markExpired()
            return null
        }
        return active
    }

    private fun markExpired() {
        val current = revision ?: return
        if (current.expired) return
        val expired = current.copy(expired = true)
        revision = expired
        recordRevision(expired)
    }

    private fun verifiedRoutes(projects: String, tasks: String, authorization: String): Routes? {
        if (key == null || !PROOF.matches(authorization)) return null
        val (issuedText, expiresText, signed) = authorization.split('.')
        val issued = issuedText.toLong()
        val expires = expiresText.toLong()
        val time = now()
        if (issued > time + CLOCK_TOLERANCE || expires - issued !in 1..MAX_LIFETIME) return null
        val revoke = projects.isEmpty() && tasks.isEmpty()
        if (!revoke && !allowedPair(projects, tasks)) return null

        val statement = listOf("deepsource-endpoints-v1", project, issuedText, expiresText, projects, tasks).joinToString("\n")
        val verified = try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(key)
                update(statement.toByteArray(Charsets.UTF_8))
                verify(Base64.getDecoder().decode(signed))
            }
        } catch (_: GeneralSecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
        if (!verified) return null

        val previous = revision
        if (previous != null && issued < previous.issuedAt) return null
        val sameRevision = previous != null && issued == previous.issuedAt
        if (previous != null && sameRevision && (statement != previous.statement || previous.expired)) return null
        if (expires <= time) {
            if (sameRevision) markExpired()
            return null
        }
        if (!sameRevision) {
            val next = EndpointRevision(issued, statement)
            if (!recordRevision(next)) return null
            revision = next
            elapsedDeadline = null
        }
        if (revoke) return null
        val deadline = elapsedDeadline ?: (elapsed() + minOf(expires - time, expires - issued))
        elapsedDeadline = deadline
        if (elapsed() >= deadline) {
            markExpired()
            return null
        }
        return Routes(projects.toHttpUrl(), tasks.toHttpUrl(), expires)
    }

    private fun allowedPair(projects: String, tasks: String): Boolean {
        if (projects == tasks) return false
        if (QUICK_TUNNEL.matches(projects) && QUICK_TUNNEL.matches(tasks)) return true
        return cloudRunEndpoints?.let { (allowedProjects, allowedTasks) ->
            projects == allowedProjects && tasks == allowedTasks && CLOUD_RUN.matches(projects) && CLOUD_RUN.matches(tasks)
        } == true
    }

    companion object {
        private const val MAX_LIFETIME = 2 * 60 * 60 * 1000L
        private const val CLOCK_TOLERANCE = 30_000L
        private const val DNS_LABEL = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"
        private val QUICK_TUNNEL = Regex("https://$DNS_LABEL\\.trycloudflare\\.com/")
        private val CLOUD_RUN = Regex("https://$DNS_LABEL(?:\\.$DNS_LABEL)?\\.run\\.app/")
        private val PROOF = Regex("[0-9]{13}\\.[0-9]{13}\\.[A-Za-z0-9+/]{80,110}={0,2}")

        fun decodeKey(value: String): PublicKey? = try {
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(value)))
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
