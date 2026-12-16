package cl.duoc.deepsource.security;

import com.google.api.core.ApiFuture;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.api.gax.rpc.ApiException;
import org.slf4j.LoggerFactory;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import com.google.cloud.firestore.Transaction;
import jakarta.annotation.PreDestroy;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public final class BusinessStore {
    private final Firestore db;
    private final String namespace;

    public BusinessStore(@Value("${deepsource.firebase.project-id}") String projectId,
                         @Value("${deepsource.firestore.test-namespace:}") String namespace) {
        var options = FirestoreOptions.newBuilder().setProjectId(projectId);
        var emulator = System.getenv("FIRESTORE_EMULATOR_HOST");
        if (emulator != null) {
            if (!projectId.startsWith("demo-") || !emulator.matches("(127\\.0\\.0\\.1|localhost):[0-9]{1,5}")) {
                throw new IllegalStateException("Firestore emulator requires a demo project and loopback");
            }
            options.setEmulatorHost(emulator).setCredentials(
                    GoogleCredentials.create(new AccessToken("owner", new java.util.Date(Long.MAX_VALUE))));
        } else if (projectId.startsWith("demo-")) {
            throw new IllegalStateException("Set FIRESTORE_EMULATOR_HOST for the demo project");
        }
        if (!namespace.isEmpty() && (emulator == null || !namespace.matches("test-[a-z0-9-]{1,80}"))) {
            throw new IllegalStateException("A test namespace is only available in Firestore Emulator");
        }
        this.namespace = namespace;
        db = options.build().getService();
    }

    @PreDestroy
    void close() throws Exception { db.close(); }

    private CollectionReference collection(String name) {
        return namespace.isEmpty() ? db.collection(name) : db.collection("test-runs").document(namespace).collection(name);
    }

    public CollectionReference projects() { return collection("projects"); }
    public CollectionReference tasks() { return collection("tasks"); }
    public CollectionReference memberships() { return collection("memberships"); }
    public CollectionReference profiles() { return collection("profiles"); }
    CollectionReference pushInstallations() { return collection("push-installations"); }
    CollectionReference pushTokens() { return collection("push-tokens"); }

    public DocumentReference project(String id) { return projects().document(resourceId(id)); }
    public DocumentReference task(String id) { return tasks().document(resourceId(id)); }

    public DocumentReference profile(String uid) {
        var collection = profiles();
        DocumentReference ref;
        try {
            ref = collection.document(uid);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid uid");
        }
        // The SDK can normalize separators, but a profile must match the UID exactly.
        if (!ref.getPath().equals(collection.getPath() + "/" + uid)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid uid");
        }
        return ref;
    }

    public DocumentReference membership(String projectId, String uid) {
        return memberships().document(resourceId(projectId) + ":" + uid);
    }

    public List<DocumentSnapshot> visibleProjects(Actor actor, boolean archived) {
        if (actor.admin()) return await(projects().get()).getDocuments().stream()
                .filter(row -> archived || !flag(row, "archived")).map(row -> (DocumentSnapshot) row).toList();
        return transaction(tx -> {
            var assignments = tx.get(memberships().whereEqualTo("uid", actor.uid())).get();
            var visible = new java.util.ArrayList<DocumentSnapshot>();
            for (var assignment : assignments.getDocuments()) {
                var row = tx.get(project(assignment.getString("projectId"))).get();
                if (row.exists() && (archived || !flag(row, "archived"))) visible.add(row);
            }
            visible.sort(Comparator.comparing(DocumentSnapshot::getId));
            return visible;
        });
    }

    public DocumentSnapshot readProject(Transaction tx, Actor actor, String id) throws Exception {
        var ref = project(id);
        if (!actor.admin() && (actor.uid().contains("/") || !tx.get(membership(id, actor.uid())).get().exists())) {
            throw missing();
        }
        var row = tx.get(ref).get();
        if (!row.exists()) throw missing();
        return row;
    }

    public <T> T transaction(Transaction.Function<T> operation) {
        return await(db.runTransaction(operation));
    }

    public static <T> T await(ApiFuture<T> future) {
        try {
            return future.get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (ExecutionException exception) {
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof ResponseStatusException response) throw response;
                if (cause instanceof ApiException api) {
                    LoggerFactory.getLogger(BusinessStore.class).warn("Firestore request failed with status {}", api.getStatusCode().getCode());
                }
            }
            throw unavailable();
        }
    }

    public static String resourceId(String id) {
        if (id == null || !id.matches("[a-zA-Z0-9-]{1,80}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid resource ID");
        }
        return id;
    }

    public static boolean flag(DocumentSnapshot row, String name) { return Boolean.TRUE.equals(row.getBoolean(name)); }

    public static int number(DocumentSnapshot row, String name) {
        var value = row.getLong(name);
        return value == null ? 0 : Math.toIntExact(value);
    }

    public static Map<String, Object> data(DocumentSnapshot row) {
        return new HashMap<>(java.util.Objects.requireNonNull(row.getData()));
    }

    public static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Record not found");
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Firestore unavailable");
    }
}
