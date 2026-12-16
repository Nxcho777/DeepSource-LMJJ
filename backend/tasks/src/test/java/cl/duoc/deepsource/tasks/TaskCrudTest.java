package cl.duoc.deepsource.tasks;

import org.junit.jupiter.api.Test;
import cl.duoc.deepsource.security.Actor;
import cl.duoc.deepsource.security.BusinessStore;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import cl.duoc.deepsource.security.FirebaseIdentity;
import cl.duoc.deepsource.security.IdentityVerifier;
import cl.duoc.deepsource.security.Role;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.mockito.Mockito.*;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class TaskCrudTest {
    private String parent;
    private String path;
    private String data;
    private static final String TEMPLATE = """
        {"id":"ev4-test","projectId":"test-parent","name":"Atlas","description":"Prueba","estimatedMinutes":120}
        """;

    private static final String NAMESPACE = "test-" + UUID.randomUUID();

    @DynamicPropertySource static void namespace(DynamicPropertyRegistry registry) {
        registry.add("deepsource.firestore.test-namespace", () -> NAMESPACE);
    }

    @Autowired MockMvc mvc;
    @Autowired BusinessStore store;

    @MockitoBean FirebaseIdentity identity;

    @BeforeEach
    void authorization() throws Exception {
        when(identity.verify("admin")).thenReturn(new Actor("admin", Role.ADMIN));
        when(identity.verify("manager")).thenReturn(new Actor("manager", Role.PROJECT_MANAGER));
        when(identity.verify("member")).thenReturn(new Actor("member", Role.COLLABORATOR));
        when(identity.verify("supervisor")).thenReturn(new Actor("supervisor", Role.SUPERVISOR));
        when(identity.verify("invalid")).thenThrow(new IdentityVerifier.InvalidIdentity(false));
        when(identity.verify("unverified")).thenThrow(new IdentityVerifier.InvalidIdentity(true));
        parent = "test-parent-" + UUID.randomUUID();
        path = "/api/v1/projects/" + parent + "/tasks";
        data = TEMPLATE.replace("test-parent", parent);
        BusinessStore.await(store.project(parent).set(Map.of("archived", false, "isCompleted", false)));
        for (String user : java.util.List.of("manager", "supervisor")) {
            BusinessStore.await(store.membership(parent, user).set(Map.of("projectId", parent, "uid", user)));
        }
    }

    private ResultActions asAdmin(MockHttpServletRequestBuilder request) throws Exception {
        return as("admin", request);
    }

    private ResultActions as(String token, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token));
    }

    @Test
    void createReadUpdateDeleteAndRetainArchivedRow() throws Exception {
        asAdmin(post(path).contentType(MediaType.APPLICATION_JSON).content(data))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value("ev4-test"));
        asAdmin(post(path).contentType(MediaType.APPLICATION_JSON).content(data))
                .andExpect(status().isConflict());
        asAdmin(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$[0].name").value("Atlas"));
        asAdmin(get(path + "/ev4-test")).andExpect(status().isOk());
        asAdmin(put(path + "/ev4-test").contentType(MediaType.APPLICATION_JSON).content(data.replace("Atlas", "Boreal")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Boreal"));
        asAdmin(delete(path + "/ev4-test")).andExpect(status().isNoContent());
        asAdmin(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        asAdmin(get(path).param("includeArchived", "true")).andExpect(jsonPath("$[0].archived").value(true));
        asAdmin(put(path + "/ev4-test").contentType(MediaType.APPLICATION_JSON).content(data))
                .andExpect(status().isConflict());
        asAdmin(get("/api/v1/projects/other/tasks/ev4-test")).andExpect(status().isNotFound());
        asAdmin(get("/api/v1/tasks").param("includeArchived", "true"))
                .andExpect(jsonPath("$[?(@.projectId == '" + parent + "')].archived").value(org.hamcrest.Matchers.contains(true)));
    }

    @Test
    void rejectsInvalidAndMissingRecords() throws Exception {
        asAdmin(post(path).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
        asAdmin(get(path + "/missing")).andExpect(status().isNotFound());
    }

    @Test
    void archivedProjectKeepsTasksReadableWithinScopeAndDisallowsWrites() throws Exception {
        var task = UUID.randomUUID().toString();
        var row = data.replace("ev4-test", task);
        asAdmin(post(path).contentType(MediaType.APPLICATION_JSON).content(row)).andExpect(status().isCreated());
        BusinessStore.await(store.project(parent).update("archived", true));

        for (String editor : java.util.List.of("admin", "manager")) {
            as(editor, post(path).contentType(MediaType.APPLICATION_JSON).content(row)).andExpect(status().isConflict());
            as(editor, put(path + "/" + task).contentType(MediaType.APPLICATION_JSON).content(row))
                    .andExpect(status().isConflict());
            as(editor, delete(path + "/" + task)).andExpect(status().isConflict());
        }
        as("supervisor", delete(path + "/" + task)).andExpect(status().isForbidden());
        as("member", get(path + "/" + task)).andExpect(status().isNotFound());
        for (String reader : java.util.List.of("admin", "manager", "supervisor")) {
            as(reader, get(path + "/" + task)).andExpect(status().isOk()).andExpect(jsonPath("$.archived").value(false));
        }
    }

    @Test
    void deniesUnauthenticatedWritesAndKeepsReadScope() throws Exception {
        var data = this.data.replace("ev4-test", "auth-task");
        mvc.perform(get("/api/v1/tasks")).andExpect(status().isUnauthorized());
        as("invalid", get("/api/v1/tasks")).andExpect(status().isUnauthorized());
        as("unverified", get("/api/v1/tasks")).andExpect(status().isForbidden());
        as("member", post(path).contentType(MediaType.APPLICATION_JSON).content(data)).andExpect(status().isForbidden());
        as("manager", post(path).contentType(MediaType.APPLICATION_JSON).content(data)).andExpect(status().isCreated());
        as("supervisor", get(path + "/auth-task")).andExpect(status().isOk());
        as("supervisor", delete(path + "/auth-task")).andExpect(status().isForbidden());
        as("member", get(path + "/auth-task")).andExpect(status().isNotFound());
    }

    @Test
    void taskIdentityMustMatchTheAuthorizedProjectForReadsAndWrites() throws Exception {
        var own = "own-" + UUID.randomUUID();
        var foreign = "foreign-" + UUID.randomUUID();
        var other = "other-" + UUID.randomUUID();
        var otherPath = "/api/v1/projects/" + other + "/tasks";
        var ownBody = data.replace("ev4-test", own);
        var foreignBody = data.replace("ev4-test", foreign).replace(parent, other);
        BusinessStore.await(store.project(other).set(Map.of("archived", false, "isCompleted", false)));
        as("manager", post(path).contentType(MediaType.APPLICATION_JSON)
                .content(ownBody.stripTrailing().replace("}", ",\"archived\":true}")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.archived").value(false));
        asAdmin(post(otherPath).contentType(MediaType.APPLICATION_JSON).content(foreignBody))
                .andExpect(status().isCreated());

        as("manager", get("/api/v1/tasks").param("includeArchived", "true"))
                .andExpect(jsonPath("$[?(@.id == '" + own + "')]").isNotEmpty())
                .andExpect(jsonPath("$[?(@.id == '" + foreign + "')]").isEmpty());
        as("manager", get(path + "/" + foreign)).andExpect(status().isNotFound());
        as("manager", put(path + "/" + foreign).contentType(MediaType.APPLICATION_JSON)
                .content(foreignBody.replace(other, parent))).andExpect(status().isNotFound());
        as("manager", delete(path + "/" + foreign)).andExpect(status().isNotFound());
        as("manager", post(otherPath).contentType(MediaType.APPLICATION_JSON)
                .content(foreignBody)).andExpect(status().isNotFound());
        as("manager", put(path + "/" + own).contentType(MediaType.APPLICATION_JSON)
                .content(ownBody.replace(parent, other))).andExpect(status().isBadRequest());
        as("manager", put(path + "/" + own).contentType(MediaType.APPLICATION_JSON)
                .content(ownBody.replace(own, foreign))).andExpect(status().isBadRequest());
        asAdmin(get(otherPath + "/" + foreign)).andExpect(status().isOk())
                .andExpect(jsonPath("$.projectId").value(other)).andExpect(jsonPath("$.archived").value(false));
    }

    @Test
    void inFlightRequestRechecksMembershipAfterIdentityVerification() throws Exception {
        var id = "revoked-" + UUID.randomUUID();
        var taskPath = path + "/" + id;
        var body = data.replace("ev4-test", id);
        as("manager", post(path).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        var verifying = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        when(identity.verify("pending-manager")).thenAnswer(invocation -> {
            verifying.countDown();
            if (!resume.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Test synchronization timed out");
            return new Actor("manager", Role.PROJECT_MANAGER);
        });
        var executor = Executors.newSingleThreadExecutor();
        try {
            var update = executor.submit(() -> as("pending-manager", put(taskPath).contentType(MediaType.APPLICATION_JSON)
                    .content(body.replace("Atlas", "Cambio"))));
            org.junit.jupiter.api.Assertions.assertTrue(verifying.await(15, TimeUnit.SECONDS));
            BusinessStore.await(store.membership(parent, "manager").delete());
            resume.countDown();
            update.get(15, TimeUnit.SECONDS).andExpect(status().isNotFound());
            as("manager", get(taskPath)).andExpect(status().isNotFound());
            asAdmin(get(taskPath)).andExpect(jsonPath("$.name").value("Atlas"));
        } finally {
            resume.countDown();
            executor.shutdownNow();
        }
    }
}
