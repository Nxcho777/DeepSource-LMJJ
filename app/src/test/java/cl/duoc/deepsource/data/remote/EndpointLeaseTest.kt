package cl.duoc.deepsource.data.remote

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class EndpointLeaseTest {
    // Public test fixture: the private scalar 1 corresponds to the curve generator.
    private val key = KeyFactory.getInstance("EC").let { factory ->
        val curve = AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }
            .getParameterSpec(ECParameterSpec::class.java)
        KeyPair(factory.generatePublic(ECPublicKeySpec(curve.generator, curve)),
            factory.generatePrivate(ECPrivateKeySpec(BigInteger.ONE, curve)))
    }
    private var time = 1_800_000_000_000L
    private val project = "deepsource-eft"
    private val projects = "https://example-projects.trycloudflare.com/"
    private val tasks = "https://example-tasks.trycloudflare.com/"
    private val cloudProjects = "https://deepsource-projects-123456789.southamerica-west1.run.app/"
    private val cloudTasks = "https://deepsource-tasks-example-uc.run.app/"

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

    @Test fun cloudRunRequiresTheConfiguredPairAndAValidSignature() {
        val signed = proof(cloudProjects, cloudTasks)
        val withoutCloudRun = EndpointLease(project, key.public, { time })
        withoutCloudRun.update(cloudProjects, cloudTasks, signed)
        assertNull(withoutCloudRun.url(Backend.PROJECTS))

        val lease = EndpointLease(project, key.public, { time }, cloudRunEndpoints = cloudProjects to cloudTasks)
        lease.update(cloudProjects, cloudTasks, proof(projects, tasks))
        assertNull(lease.url(Backend.TASKS))
        lease.update(cloudProjects, cloudTasks, signed)
        assertEquals(cloudProjects, lease.url(Backend.PROJECTS).toString())
        assertEquals(cloudTasks, lease.url(Backend.TASKS).toString())
    }

    @Test fun rejectsUnapprovedCloudRunHostsAndMixedPairsEvenWhenSigned() {
        val lease = EndpointLease(project, key.public, { time }, cloudRunEndpoints = cloudProjects to cloudTasks)
        val invalid = listOf(
            "https://another-service.run.app/" to cloudTasks,
            cloudTasks to cloudProjects,
            cloudProjects to projects,
            projects to cloudTasks,
            cloudProjects to cloudProjects,
            cloudProjects.replace("run.app/", "run.app.evil.test/") to cloudTasks,
            cloudProjects.replace("run.app/", "run.app:443/") to cloudTasks,
            cloudProjects.replace("https://", "http://") to cloudTasks,
            cloudProjects.replace("https://", "https://user@") to cloudTasks,
            "${cloudProjects}?q=1" to cloudTasks,
            "${cloudProjects}#fragment" to cloudTasks,
            "${cloudProjects}api" to cloudTasks
        )
        for ((p, t) in invalid) {
            lease.update(p, t, proof(p, t, expires = time + CLOUD_RUN_YEAR))
            assertNull(lease.url(Backend.PROJECTS))
            assertNull(lease.url(Backend.TASKS))
        }
    }

    @Test fun onlyExactCloudRunPairCanUse365DaysAndExpiresOnEitherClock() {
        val originTime = time
        var elapsed = 0L
        val exact = cloudProjects to cloudTasks
        val lease = EndpointLease(project, key.public, { time }, elapsed = { elapsed }, cloudRunEndpoints = exact)
        lease.update(cloudProjects, cloudTasks, proof(cloudProjects, cloudTasks, expires = time + CLOUD_RUN_YEAR + 1))
        assertNull(lease.url(Backend.PROJECTS))
        val year = proof(cloudProjects, cloudTasks, expires = time + CLOUD_RUN_YEAR)
        lease.update(cloudProjects, cloudTasks, year)
        assertEquals(cloudTasks, lease.url(Backend.TASKS).toString())
        elapsed = CLOUD_RUN_YEAR - 1
        time = originTime + 1
        lease.update(cloudProjects, cloudTasks, year)
        assertEquals(cloudProjects, lease.url(Backend.PROJECTS).toString())
        elapsed++
        assertNull(lease.url(Backend.TASKS))

        val wallClock = EndpointLease(project, key.public, { time }, elapsed = { 0L }, cloudRunEndpoints = exact)
        wallClock.update(cloudProjects, cloudTasks, year)
        time = originTime + CLOUD_RUN_YEAR
        assertNull(wallClock.url(Backend.PROJECTS))
    }

    @Test fun cloudflareAndRevocationRetainTheShortLimit() {
        val lease = EndpointLease(project, key.public, { time }, cloudRunEndpoints = cloudProjects to cloudTasks)
        val limit = 7_200_000L
        lease.update(projects, tasks, proof(projects, tasks, expires = time + limit + 1))
        assertNull(lease.url(Backend.TASKS))
        val valid = proof(projects, tasks, expires = time + limit)
        lease.update(projects, tasks, valid)
        assertEquals(tasks, lease.url(Backend.TASKS).toString())
        time++
        lease.update("", "", proof("", "", expires = time + limit + 1))
        lease.update(projects, tasks, valid)
        assertEquals(tasks, lease.url(Backend.TASKS).toString())
        lease.update("", "", proof("", "", expires = time + limit))
        lease.update(projects, tasks, valid)
        assertNull(lease.url(Backend.TASKS))
    }

    @Test fun lateRevocationStillPreventsReplayOfAnUnexpiredCloudRunLease() {
        val origin = time
        val exact = cloudProjects to cloudTasks
        val original = proof(cloudProjects, cloudTasks, expires = origin + CLOUD_RUN_YEAR)
        val revoked = proof("", "", issued = origin + 1)
        var stored: EndpointRevision? = null
        time += 90_000
        val lease = EndpointLease(project, key.public, { time }, { stored = it; true }, cloudRunEndpoints = exact)
        lease.update("", "", revoked)
        assertTrue(checkNotNull(stored).expired)
        val restarted = EndpointLease(project, key.public, { time }, initialRevision = stored, cloudRunEndpoints = exact)
        restarted.update(cloudProjects, cloudTasks, original)
        assertNull(restarted.url(Backend.TASKS))
    }

    @Test fun switchesToCloudflareAndBackWithoutAcceptingStaleCloudLeases() {
        val cloudRun = cloudProjects to cloudTasks
        var saved: EndpointRevision? = null
        val lease = EndpointLease(project, key.public, { time }, { saved = it; true }, cloudRunEndpoints = cloudRun)
        val original = proof(cloudProjects, cloudTasks, expires = time + CLOUD_RUN_YEAR)
        lease.update(cloudProjects, cloudTasks, original)
        assertEquals(cloudProjects, lease.url(Backend.PROJECTS).toString())
        time++
        val fallback = proof(projects, tasks)
        lease.update(projects, tasks, fallback)
        assertEquals(tasks, lease.url(Backend.TASKS).toString())
        lease.update(cloudProjects, cloudTasks, original)
        assertNull(lease.url(Backend.PROJECTS))

        time++
        val renewed = proof(cloudProjects, cloudTasks)
        lease.update(cloudProjects, cloudTasks, renewed)
        assertEquals(cloudTasks, lease.url(Backend.TASKS).toString())
        time += 60_000
        assertNull(lease.url(Backend.TASKS))
        lease.update("", "", proof("", ""))
        val restarted = EndpointLease(project, key.public, { time }, initialRevision = saved, cloudRunEndpoints = cloudRun)
        restarted.update(cloudProjects, cloudTasks, renewed)
        assertNull(restarted.url(Backend.TASKS))
        restarted.update(projects, tasks, fallback)
        assertNull(restarted.url(Backend.PROJECTS))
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

    companion object {
        private const val CLOUD_RUN_YEAR = 365L * 24 * 60 * 60 * 1000
    }
}
