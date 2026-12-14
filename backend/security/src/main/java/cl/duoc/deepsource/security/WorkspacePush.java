package cl.duoc.deepsource.security;

import com.google.cloud.firestore.DocumentSnapshot;
import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public final class WorkspacePush {
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(WorkspacePush.class);
    private final BusinessStore store;
    private final FirebaseIdentity identity;
    private final boolean enabled;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 2, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(128), (job, pool) -> LOG.warn("Workspace push queue full"));

    WorkspacePush(BusinessStore store, FirebaseIdentity identity,
                  @Value("${deepsource.firebase.project-id}") String project,
                  @Value("${deepsource.push.enabled:false}") boolean enabled) {
        if (enabled && project.startsWith("demo-")) throw new IllegalArgumentException("FCM requires a registered project");
        this.enabled = enabled;
        this.store = store;
        this.identity = identity;
    }

    public void assignment(String uid) { submit(() -> sendFor(uid, "assignment")); }

    public void catalogUpdated(String projectId, String actorUid) {
        submit(() -> {
            var members = BusinessStore.await(store.memberships().whereEqualTo("projectId", projectId).limit(250).get());
            members.getDocuments().stream().map(doc -> doc.getString("uid")).distinct()
                    .filter(uid -> !actorUid.equals(uid)).forEach(uid -> sendFor(uid, "catalog"));
        });
    }

    private void submit(Runnable event) {
        if (!enabled) return;
        executor.execute(() -> {
            try { event.run(); }
            catch (RuntimeException error) { LOG.warn("Workspace push dispatch unavailable"); }
        });
    }

    private void sendFor(String uid, String event) {
        var cutoff = Instant.now().minus(Duration.ofDays(30)).getEpochSecond();
        var devices = BusinessStore.await(store.pushTokens().whereEqualTo("uid", uid).limit(12).get());
        for (var target : devices.getDocuments()) {
            Long updatedAt = target.getLong("updatedAt");
            if (updatedAt == null || updatedAt < cutoff) continue;
            send(target, event);
        }
    }

    private void send(DocumentSnapshot target, String event) {
        var binding = target.getString("binding");
        try {
            FirebaseMessaging.getInstance(identity.app()).send(Message.builder()
                    .setToken(target.getString("token"))
                    .putData("event", event)
                    .putData("binding", binding)
                    .setAndroidConfig(AndroidConfig.builder().setTtl(Duration.ofMinutes(15).toMillis()).build())
                    .build());
        } catch (FirebaseMessagingException error) {
            if (error.getMessagingErrorCode() == MessagingErrorCode.UNREGISTERED) {
                store.transaction(tx -> {
                    var latest = tx.get(target.getReference()).get();
                    if (binding.equals(latest.getString("binding"))) tx.update(target.getReference(), "updatedAt", 0L);
                    return null;
                });
            } else LOG.warn("Workspace push delivery failed ({})", error.getMessagingErrorCode());
        }
    }

    @PreDestroy
    void stop() { executor.shutdownNow(); }
}
