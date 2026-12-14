package cl.duoc.deepsource.security;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SecurityControlsTest {
    @Test
    void quotaAllowsIndependentKeysAndReclaimsExpiredCapacity() {
        var clock = new AtomicLong();
        var quota = new RequestQuota(2, clock::get);
        assertTrue(quota.allow("a", 1));
        assertFalse(quota.allow("a", 1));
        assertTrue(quota.allow("b", 2));
        assertTrue(quota.allow("b", 2));
        assertFalse(quota.allow("b", 2));
        assertFalse(quota.allow("c", 1));
        clock.addAndGet(Duration.ofMinutes(1).toNanos());
        assertTrue(quota.allow("c", 1));
        assertTrue(quota.allow("a", 1));
    }

    @Test
    void demoIsIsolatedAndProductionCannotEnforceWithoutThePhysicalCheck() {
        String app = "1:12345:android:abcdef";
        var local = new AppAttestation(null, "demo-local", "auto", "", false);
        assertEquals(AppAttestation.Result.LOCAL, local.inspect(Collections.emptyEnumeration()));
        assertThrows(IllegalArgumentException.class, () -> new AppAttestation(null, "demo-local", "observe", app, false));
        assertThrows(IllegalArgumentException.class, () -> new AppAttestation(null, "production", "auto", "", false));
        assertThrows(IllegalArgumentException.class, () -> new AppAttestation(null, "production", "enforce", app, false));
        var enforced = new AppAttestation(null, "production", "enforce", app, true);
        var observed = new AppAttestation(null, "production", "auto", app, false);
        assertEquals(AppAttestation.Result.MISSING, observed.inspect(Collections.emptyEnumeration()));
        assertEquals(AppAttestation.Result.INVALID,
                observed.inspect(Collections.enumeration(List.of("invalid token"))));
        assertEquals(AppAttestation.Result.INVALID,
                observed.inspect(Collections.enumeration(List.of("a.b.c", "d.e.f"))));
        assertFalse(observed.denies(AppAttestation.Result.MISSING));
        assertTrue(enforced.denies(AppAttestation.Result.INVALID));
        assertTrue(enforced.denies(AppAttestation.Result.UNAVAILABLE));
        assertFalse(enforced.denies(AppAttestation.Result.VALID));
    }

    @Test
    void uidAndAddressBudgetsDoNotReplaceIdentityChecks() throws Exception {
        var verifier = mock(IdentityVerifier.class);
        var attestation = mock(AppAttestation.class);
        when(verifier.verify("valid")).thenReturn(new Actor("uid", Role.ADMIN, "", ""));
        when(attestation.inspect(any())).thenReturn(AppAttestation.Result.LOCAL);
        var filter = new ApiSecurity.FirebaseFilter(verifier, attestation, 4, 2, 1);
        try {
            assertEquals(401, invoke(filter, "GET", null).getStatus());
            assertEquals(204, invoke(filter, "PUT", "Bearer valid").getStatus());
            var tooMany = invoke(filter, "DELETE", "Bearer valid");
            assertEquals(429, tooMany.getStatus());
            assertEquals("60", tooMany.getHeader("Retry-After"));
            assertEquals(204, invoke(filter, "GET", "Bearer valid").getStatus());
            assertEquals(429, invoke(filter, "GET", "Bearer valid").getStatus());
            verify(verifier, times(3)).verify("valid");
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    private static MockHttpServletResponse invoke(ApiSecurity.FirebaseFilter filter, String method, String header)
            throws Exception {
        var request = new MockHttpServletRequest(method, "/api/v1/projects");
        if (header != null) request.addHeader("Authorization", header);
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (input, output) -> ((MockHttpServletResponse) output).setStatus(204));
        return response;
    }
}
