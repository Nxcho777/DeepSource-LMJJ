package cl.duoc.deepsource.security;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import com.google.firebase.ErrorCode;
import com.google.firebase.auth.AuthErrorCode;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseToken;
import com.google.firebase.auth.UserRecord;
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

    @Test
    void rejectsAmbiguousCredentialsAndOversizedDeclaredBodiesBeforeFirebase() throws Exception {
        var verifier = mock(IdentityVerifier.class);
        var attestation = mock(AppAttestation.class);
        var filter = new ApiSecurity.FirebaseFilter(verifier, attestation, 10, 10, 10);
        var duplicate = new MockHttpServletRequest("POST", "/api/v1/projects");
        duplicate.addHeader("Authorization", List.of("Bearer first", "Bearer second"));
        assertEquals(401, invoke(filter, duplicate).getStatus());

        var large = new MockHttpServletRequest("POST", "/api/v1/projects") {
            @Override public long getContentLengthLong() { return 4L * 1024 * 1024 + 1; }
        };
        large.addHeader("Authorization", "Bearer valid");
        assertEquals(413, invoke(filter, large).getStatus());
        verifyNoInteractions(verifier, attestation);
    }

    @Test
    void transportQuotaIgnoresForwardedHeadersAndKeepsAddressesIndependent() throws Exception {
        var verifier = mock(IdentityVerifier.class);
        var filter = new ApiSecurity.FirebaseFilter(verifier, mock(AppAttestation.class), 1, 10, 10);
        var request = new MockHttpServletRequest("GET", "/api/v1/projects");
        request.setRemoteAddr("192.0.2.1");
        request.addHeader("X-Forwarded-For", "192.0.2.2");
        assertEquals(401, invoke(filter, request).getStatus());
        request.removeHeader("X-Forwarded-For");
        request.addHeader("X-Forwarded-For", "192.0.2.3");
        var blocked = invoke(filter, request);
        assertEquals(429, blocked.getStatus());
        assertEquals("60", blocked.getHeader("Retry-After"));
        request.setRemoteAddr("192.0.2.2");
        assertEquals(401, invoke(filter, request).getStatus());
        verifyNoInteractions(verifier);
    }

    @Test
    void authenticationFailuresKeepStatusAndDoNotExposeProviderDetails() throws Exception {
        var verifier = mock(IdentityVerifier.class);
        var attestation = mock(AppAttestation.class);
        when(verifier.verify("invalid")).thenThrow(new IdentityVerifier.InvalidIdentity(false));
        when(verifier.verify("unverified")).thenThrow(new IdentityVerifier.InvalidIdentity(true));
        when(verifier.verify("unavailable")).thenThrow(new IdentityVerifier.IdentityUnavailable());
        var filter = new ApiSecurity.FirebaseFilter(verifier, attestation, 10, 10, 10);
        assertEquals(401, invoke(filter, "GET", "Bearer invalid").getStatus());
        assertEquals(403, invoke(filter, "GET", "Bearer unverified").getStatus());
        var unavailable = invoke(filter, "GET", "Bearer unavailable");
        assertEquals(503, unavailable.getStatus());
        assertEquals("", unavailable.getContentAsString());
        verifyNoInteractions(attestation);
    }

    @Test
    void firebaseClassificationAndAccountChecksFailClosedWithoutCaching() throws Exception {
        var auth = mock(FirebaseAuth.class);
        String project = System.getenv("FIREBASE_AUTH_EMULATOR_HOST") == null ? "local-test" : "demo-deepsource";
        var identity = new FirebaseIdentity(project) {
            @Override FirebaseAuth auth() { return auth; }
        };
        assertThrows(IdentityVerifier.InvalidIdentity.class, () -> identity.verify("malformed"));
        verifyNoInteractions(auth);
        String compact = "header.payload.signature";
        when(auth.verifyIdToken(compact)).thenThrow(new FirebaseAuthException(
                ErrorCode.INVALID_ARGUMENT, "fixture", null, null, AuthErrorCode.CERTIFICATE_FETCH_FAILED));
        assertThrows(IdentityVerifier.IdentityUnavailable.class, () -> identity.verify(compact));
        doThrow(new FirebaseAuthException(ErrorCode.UNAVAILABLE, "fixture", null, null, AuthErrorCode.REVOKED_ID_TOKEN))
                .when(auth).verifyIdToken(compact);
        assertThrows(IdentityVerifier.InvalidIdentity.class, () -> identity.verify(compact));

        var token = mock(FirebaseToken.class);
        var account = mock(UserRecord.class);
        when(token.getUid()).thenReturn("uid");
        when(token.isEmailVerified()).thenReturn(true);
        when(token.getClaims()).thenReturn(java.util.Map.of("auth_time", 42L, "role", "ADMIN"));
        when(account.isEmailVerified()).thenReturn(true);
        when(account.getCustomClaims()).thenReturn(java.util.Map.of("role", "ADMIN"));
        doReturn(token).when(auth).verifyIdToken(compact);
        when(auth.getUser("uid")).thenThrow(new FirebaseAuthException(
                ErrorCode.DEADLINE_EXCEEDED, "fixture", null, null, null));
        assertThrows(IdentityVerifier.IdentityUnavailable.class, () -> identity.verify(compact));
        doReturn(account).when(auth).getUser("uid");
        assertEquals(Role.ADMIN, identity.verify(compact).role());
        when(account.getTokensValidAfterTimestamp()).thenReturn(43_000L);
        assertThrows(IdentityVerifier.InvalidIdentity.class, () -> identity.verify(compact));
        when(account.getTokensValidAfterTimestamp()).thenReturn(0L);
        when(account.isDisabled()).thenReturn(true);
        assertThrows(IdentityVerifier.InvalidIdentity.class, () -> identity.verify(compact));
        verify(auth, times(4)).getUser("uid");
    }

    private static MockHttpServletResponse invoke(ApiSecurity.FirebaseFilter filter, String method, String header)
            throws Exception {
        var request = new MockHttpServletRequest(method, "/api/v1/projects");
        if (header != null) request.addHeader("Authorization", header);
        return invoke(filter, request);
    }

    private static MockHttpServletResponse invoke(ApiSecurity.FirebaseFilter filter, MockHttpServletRequest request)
            throws Exception {
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (input, output) -> ((MockHttpServletResponse) output).setStatus(204));
        return response;
    }
}
