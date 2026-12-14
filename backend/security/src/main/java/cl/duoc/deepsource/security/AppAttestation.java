package cl.duoc.deepsource.security;

import com.google.firebase.appcheck.FirebaseAppCheck;
import com.google.firebase.appcheck.FirebaseAppCheckException;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
final class AppAttestation {
    enum Mode { LOCAL, OBSERVE, ENFORCE }
    enum Result { LOCAL, VALID, MISSING, INVALID, UNAVAILABLE }

    private final FirebaseIdentity firebase;
    private final Mode mode;
    private final List<String> allowedApps;

    AppAttestation(FirebaseIdentity firebase,
                   @Value("${deepsource.firebase.project-id}") String project,
                   @Value("${deepsource.app-check.mode:auto}") String setting,
                   @Value("${deepsource.app-check.apps:}") String appIds,
                   @Value("${deepsource.app-check.physical-apk-verified:false}") boolean physicalApkVerified) {
        this.firebase = firebase;
        boolean demo = project.startsWith("demo-");
        mode = switch (setting) {
            case "auto" -> demo ? Mode.LOCAL : Mode.OBSERVE;
            case "observe" -> Mode.OBSERVE;
            case "enforce" -> Mode.ENFORCE;
            default -> throw new IllegalArgumentException("Invalid App Check mode");
        };
        allowedApps = java.util.Arrays.stream(appIds.split(",")).map(String::trim).filter(id -> !id.isEmpty()).toList();
        if (demo != (mode == Mode.LOCAL)) throw new IllegalArgumentException("Demo uses isolated authentication only");
        if (!demo && (allowedApps.isEmpty() || allowedApps.stream().anyMatch(id -> !id.matches("1:[0-9]+:android:[a-f0-9]+")))) {
            throw new IllegalArgumentException("Configure the registered Firebase Android app IDs");
        }
        if (mode == Mode.ENFORCE && !physicalApkVerified) {
            throw new IllegalArgumentException("App Check enforcement requires physical APK verification");
        }
    }

    boolean denies(Result result) {
        return mode == Mode.ENFORCE && result != Result.VALID;
    }

    Result inspect(java.util.Enumeration<String> headers) {
        if (mode == Mode.LOCAL) return Result.LOCAL;
        if (!headers.hasMoreElements()) return Result.MISSING;
        String token = headers.nextElement();
        if (headers.hasMoreElements() || token.length() > 8192 || !token.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")) {
            return Result.INVALID;
        }
        try {
            var app = FirebaseAppCheck.getInstance(firebase.app()).verifyToken(token);
            return allowedApps.contains(app.getAppId()) ? Result.VALID : Result.INVALID;
        } catch (FirebaseAppCheckException error) {
            return error.getAppCheckErrorCode() != com.google.firebase.appcheck.AppCheckErrorCode.INTERNAL_ERROR
                    ? Result.INVALID : Result.UNAVAILABLE;
        } catch (IllegalStateException error) {
            return Result.UNAVAILABLE;
        }
    }
}
