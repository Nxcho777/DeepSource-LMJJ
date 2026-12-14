package cl.duoc.deepsource.data.remote

import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class EndpointLeaseTest {
    private val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private var time = 1_800_000_000_000L
    private val project = "deepsource-eft"
    private val projects = "https://example-projects.trycloudflare.com/"
    private val tasks = "https://example-tasks.trycloudflare.com/"

    private fun proof(p: String, t: String, issued: Long = time, expires: Long = issued + 60_000, name: String = project): String {
        val statement = listOf("deepsource-endpoints-v1", name, issued, expires, p, t).joinToString("\n")
        val signature = Signature.getInstance("SHA256withECDSA").apply {
            initSign(key.private)
            update(statement.toByteArray())
        }.sign()
        return "$issued.$expires.${Base64.getEncoder().encodeToString(signature)}"
    }

    @Test fun authorizesOnlyTheSignedPairAndExpiresAtDispatch() {
        val decoded = EndpointLease.decodeKey(Base64.getEncoder().encodeToString(key.public.encoded))
        val lease = EndpointLease(project, decoded, { time })
        assertNull(lease.url(Backend.PROJECTS))
        lease.update(projects, tasks, proof(projects, tasks))
        assertEquals(projects, lease.url(Backend.PROJECTS).toString())
        assertEquals(tasks, lease.url(Backend.TASKS).toString())
        lease.update(tasks, projects, proof(projects, tasks))
        assertNull(lease.url(Backend.PROJECTS))
        lease.update(projects, tasks, proof(projects, tasks))
        time += 60_000
        assertNull(lease.url(Backend.TASKS))
    }

    @Test fun rejectsInvalidOriginsAndLeasesEvenWhenSigned() {
        val lease = EndpointLease(project, key.public, { time })
        val invalid = listOf("", "http://alpha.trycloudflare.com/", "https://alpha.trycloudflare.com.local/",
            "https://x.alpha.trycloudflare.com/", "https://alpha.trycloudflare.com:443/", "https://127.0.0.1/",
            "https://a@alpha.trycloudflare.com/", "https://alpha.trycloudflare.com/a", "https://alpha.trycloudflare.com/?q=1",
            "https://alpha.trycloudflare.com/#x", tasks)
        for (url in invalid) {
            lease.update(url, tasks, proof(url, tasks))
            assertNull(url, lease.url(Backend.PROJECTS))
        }
        for (value in listOf("", proof(projects, tasks, time + 30_001),
            proof(projects, tasks, expires = time + 7_200_001), proof(projects, tasks, name = "different-project"))) {
            lease.update(projects, tasks, value)
            assertNull(lease.url(Backend.TASKS))
        }
        assertNull(EndpointLease.decodeKey("not a key"))
    }

    @Test fun revocationAndRotationRejectRollbackAcrossProcessRestart() {
        var saved: EndpointRevision? = null
        val lease = EndpointLease(project, key.public, { time }, { saved = it; true })
        val original = proof(projects, tasks)
        lease.update(projects, tasks, original)
        time++
        val rotated = "https://replacement.trycloudflare.com/"
        lease.update(rotated, tasks, proof(rotated, tasks))
        assertEquals(rotated, lease.url(Backend.PROJECTS).toString())
        time++
        lease.update("", "", proof("", ""))
        assertNull(lease.url(Backend.PROJECTS))
        val restarted = EndpointLease(project, key.public, { time }, initialRevision = saved)
        restarted.update(projects, tasks, original)
        assertNull(restarted.url(Backend.TASKS))
        restarted.update(projects, tasks, proof(projects, tasks))
        assertNull(restarted.url(Backend.TASKS))
        time++
        restarted.update(projects, tasks, proof(projects, tasks))
        assertEquals(tasks, restarted.url(Backend.TASKS).toString())
    }

    @Test fun sameProofCannotReviveAfterTheClockMovesBack() {
        var saved: EndpointRevision? = null
        val lease = EndpointLease(project, key.public, { time }, { saved = it; true })
        val originalTime = time
        val statement = proof(projects, tasks)
        lease.update(projects, tasks, statement)
        time += 60_000
        assertNull(lease.url(Backend.PROJECTS))
        time = originalTime + 5_000
        assertNull(lease.url(Backend.PROJECTS))
        lease.update(projects, tasks, statement)
        assertNull(lease.url(Backend.TASKS))
        assertTrue(checkNotNull(saved).expired)
        val restarted = EndpointLease(project, key.public, { time }, initialRevision = saved)
        restarted.update(projects, tasks, statement)
        assertNull(restarted.url(Backend.TASKS))
        lease.update(projects, tasks, proof(projects, tasks))
        assertEquals(tasks, lease.url(Backend.TASKS).toString())
    }

    @Test fun startupOnlyPersistsExpiryOfAnAlreadyKnownVerifiedRevision() {
        var saved: EndpointRevision? = null
        val record: (EndpointRevision) -> Boolean = { saved = it; true }
        val proof = proof(projects, tasks)
        val originalTime = time
        EndpointLease(project, key.public, { time }, record).update(projects, tasks, proof)
        val restarted = EndpointLease(project, key.public, { time }, record, initialRevision = saved)
        time += 61_000
        restarted.update(tasks, projects, proof)
        assertFalse(checkNotNull(saved).expired)
        restarted.update(projects, tasks, proof)
        assertTrue(checkNotNull(saved).expired)
        time = originalTime
        val rewound = EndpointLease(project, key.public, { time }, initialRevision = saved)
        rewound.update(projects, tasks, proof)
        assertNull(rewound.url(Backend.PROJECTS))
    }

    @Test fun wallClockRollbackCannotExtendElapsedLifetimeOrResetItOnRefresh() {
        var elapsed = 100L
        val lease = EndpointLease(project, key.public, { time }, elapsed = { elapsed })
        val statement = proof(projects, tasks)
        lease.update(projects, tasks, statement)
        elapsed += 59_000
        time -= 1_000
        lease.update(projects, tasks, statement)
        assertEquals(projects, lease.url(Backend.PROJECTS).toString())
        elapsed += 1_000
        assertNull(lease.url(Backend.PROJECTS))
        lease.update(projects, tasks, statement)
        assertNull(lease.url(Backend.TASKS))
    }

    @Test fun routesRemainUnavailableWhenTheRevisionCannotBePersisted() {
        var accept = false
        val lease = EndpointLease(project, key.public, { time }, { accept })
        val statement = proof(projects, tasks)
        lease.update(projects, tasks, statement)
        assertNull(lease.url(Backend.PROJECTS))
        accept = true
        lease.update(projects, tasks, statement)
        assertEquals(projects, lease.url(Backend.PROJECTS).toString())
    }
}
