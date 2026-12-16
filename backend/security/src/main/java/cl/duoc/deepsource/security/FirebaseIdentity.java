package cl.duoc.deepsource.security;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.ErrorCode;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.AuthErrorCode;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseToken;
import com.google.firebase.auth.UserRecord;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class FirebaseIdentity implements IdentityVerifier {
    private static final Pattern COMPACT_TOKEN = Pattern.compile("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]*");
    private final String projectId;
    private final String emulatorHost;
    private FirebaseApp app;

    public FirebaseIdentity(@Value("${deepsource.firebase.project-id}") String projectId) {
        this.projectId = projectId;
        this.emulatorHost = System.getenv("FIREBASE_AUTH_EMULATOR_HOST");
        if (emulatorHost != null && (!projectId.startsWith("demo-")
                || !emulatorHost.matches("(127\\.0\\.0\\.1|localhost):[0-9]{1,5}"))) {
            throw new IllegalStateException("Authentication emulator requires a loopback host and demo project");
        }
        if (emulatorHost == null && projectId.startsWith("demo-")) {
            throw new IllegalStateException("Set FIREBASE_AUTH_EMULATOR_HOST for the demo project");
        }
    }

    synchronized FirebaseApp app() {
        if (app != null) return app;
        try {
            GoogleCredentials credentials = emulatorHost == null ? GoogleCredentials.getApplicationDefault()
                    : GoogleCredentials.create(new AccessToken("owner", new Date(Long.MAX_VALUE)));
            var options = FirebaseOptions.builder().setProjectId(projectId).setCredentials(credentials).build();
            app = FirebaseApp.initializeApp(options);
            return app;
        } catch (IOException exception) {
            throw new IllegalStateException("Application Default Credentials are unavailable", exception);
        }
    }

    FirebaseAuth auth() { return FirebaseAuth.getInstance(app()); }

    @Override
    public Actor verify(String token) throws InvalidIdentity, IdentityUnavailable {
        if (token == null || !COMPACT_TOKEN.matcher(token).matches() || (emulatorHost == null && token.endsWith("."))) {
            throw new InvalidIdentity(false);
        }
        try {
            FirebaseToken identity = auth().verifyIdToken(token);
            var account = auth().getUser(identity.getUid());
            Object authTime = identity.getClaims().get("auth_time");
            if (account.isDisabled() || !(authTime instanceof Number seconds)
                    || seconds.longValue() * 1000L < account.getTokensValidAfterTimestamp()) {
                throw new InvalidIdentity(false);
            }
            if (!identity.isEmailVerified() || !account.isEmailVerified()) throw new InvalidIdentity(true);
            var tokenRole = Role.fromClaim(identity.getClaims().get("role"));
            var accountRole = Role.fromClaim(account.getCustomClaims().get("role"));
            if (tokenRole != accountRole) throw new InvalidIdentity(false);
            return new Actor(identity.getUid(), accountRole, java.util.Objects.toString(account.getEmail(), ""),
                    java.util.Objects.toString(account.getDisplayName(), ""));
        } catch (FirebaseAuthException exception) {
            var authCode = exception.getAuthErrorCode();
            if (authCode == AuthErrorCode.CERTIFICATE_FETCH_FAILED
                    || (authCode == null && isTransient(exception.getErrorCode()))) {
                throw new IdentityUnavailable();
            }
            throw new InvalidIdentity(false);
        } catch (IllegalArgumentException exception) {
            throw new InvalidIdentity(false);
        }
    }

    private static boolean isTransient(ErrorCode code) {
        return code == ErrorCode.UNAVAILABLE || code == ErrorCode.DEADLINE_EXCEEDED
                || code == ErrorCode.RESOURCE_EXHAUSTED || code == ErrorCode.INTERNAL;
    }

    public void setRole(String uid, Role role) throws FirebaseAuthException {
        var claims = new HashMap<>(auth().getUser(uid).getCustomClaims());
        claims.put("role", role.name());
        auth().setCustomUserClaims(uid, claims);
    }

    public AccountPage accounts(String query, String cursor) throws FirebaseAuthException {
        var page = auth().listUsers(cursor, 100);
        var users = new ArrayList<DirectoryAccount>();
        for (var account : page.getValues()) {
            var name = Objects.toString(account.getDisplayName(), "");
            var email = Objects.toString(account.getEmail(), "");
            if (!contains(name, query) && !contains(email, query) && !contains(account.getUid(), query)) continue;
            users.add(directoryAccount(account));
        }
        return new AccountPage(List.copyOf(users), page.getNextPageToken());
    }

    private static boolean contains(String value, String query) {
        return value.toLowerCase(Locale.ROOT).contains(query);
    }

    public DirectoryAccount directoryAccount(String uid) throws FirebaseAuthException {
        return directoryAccount(auth().getUser(uid));
    }

    private static DirectoryAccount directoryAccount(UserRecord account) {
        Role role;
        try {
            role = Role.fromClaim(account.getCustomClaims().get("role"));
        } catch (IllegalArgumentException invalidRole) {
            role = null;
        }
        return new DirectoryAccount(account.getUid(), Objects.toString(account.getDisplayName(), ""),
                Objects.toString(account.getEmail(), ""), role, account.isEmailVerified(), account.isDisabled());
    }

    public record DirectoryAccount(String uid, String name, String email, Role role, boolean emailVerified, boolean disabled) {}

    public record AccountPage(List<DirectoryAccount> users, String nextCursor) {}
}
