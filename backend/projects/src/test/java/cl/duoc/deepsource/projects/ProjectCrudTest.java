package cl.duoc.deepsource.projects;

import org.junit.jupiter.api.Test;
import cl.duoc.deepsource.security.Actor;
import cl.duoc.deepsource.security.BusinessStore;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.util.UUID;
import java.util.Map;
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
class ProjectCrudTest {
    private static final String PATH = "/api/v1/projects";
    private static final String DATA = """
        {"id":"ev4-test","name":"Atlas","description":"Prueba","client":"Equipo","totalMinutes":120,"iconIndex":9,"isCompleted":false}
        """;

    private static final String NAMESPACE = "test-" + UUID.randomUUID();

    @DynamicPropertySource static void namespace(DynamicPropertyRegistry registry) {
        registry.add("deepsource.firestore.test-namespace", () -> NAMESPACE);
    }

    @Autowired MockMvc mvc;

    @MockitoBean FirebaseIdentity identity;

    @BeforeEach
    void authorization() throws Exception {
        when(identity.verify("admin")).thenReturn(new Actor("admin", Role.ADMIN));
        when(identity.verify("manager")).thenReturn(new Actor("manager", Role.PROJECT_MANAGER));
        when(identity.verify("member")).thenReturn(new Actor("member", Role.COLLABORATOR));
        when(identity.verify("supervisor")).thenReturn(new Actor("supervisor", Role.SUPERVISOR));
        when(identity.verify("invalid")).thenThrow(new IdentityVerifier.InvalidIdentity(false));
        when(identity.verify("unverified")).thenThrow(new IdentityVerifier.InvalidIdentity(true));
        when(identity.directoryAccount(anyString())).thenAnswer(invocation -> {
            String uid = invocation.getArgument(0);
            return new FirebaseIdentity.DirectoryAccount(uid, uid, "", Role.COLLABORATOR, true, uid.equals("disabled"));
        });
    }

    private ResultActions asAdmin(MockHttpServletRequestBuilder request) throws Exception {
        return as("admin", request);
    }

    private ResultActions as(String token, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token));
    }

    @Test
    void createReadUpdateDeleteAndRetainArchivedRow() throws Exception {
        asAdmin(post(PATH).contentType(MediaType.APPLICATION_JSON).content(DATA))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.id").value("ev4-test"));
        asAdmin(post(PATH).contentType(MediaType.APPLICATION_JSON).content(DATA))
                .andExpect(status().isConflict());
        asAdmin(get(PATH)).andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == 'ev4-test')].name").value(org.hamcrest.Matchers.contains("Atlas")));
        asAdmin(get(PATH + "/ev4-test")).andExpect(status().isOk());
        asAdmin(put(PATH + "/ev4-test").contentType(MediaType.APPLICATION_JSON).content(DATA.replace("Atlas", "Boreal")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Boreal"));
        asAdmin(delete(PATH + "/ev4-test")).andExpect(status().isNoContent());
        asAdmin(get(PATH)).andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == 'ev4-test')]").isEmpty());
        asAdmin(get(PATH).param("includeArchived", "true")).andExpect(jsonPath("$[?(@.id == 'ev4-test')].archived").value(org.hamcrest.Matchers.contains(true)));
        asAdmin(put(PATH + "/ev4-test").contentType(MediaType.APPLICATION_JSON).content(DATA))
                .andExpect(status().isConflict());
    }

    @Test
    void rejectsInvalidAndMissingRecords() throws Exception {
        asAdmin(post(PATH).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
        asAdmin(get(PATH + "/missing")).andExpect(status().isNotFound());
    }

    @Test
    void rejectsNoncanonicalProfileIdentityWithoutChangingTheExistingProfile() throws Exception {
        when(identity.verify("profile-owner")).thenReturn(new Actor("scope-member", Role.COLLABORATOR));
        when(identity.verify("alternate-identity")).thenReturn(new Actor("scope-member/", Role.COLLABORATOR));
        var profile = "/api/v1/accounts/me/profile";
        as("profile-owner", put(profile).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Original\"}"))
                .andExpect(status().isOk());
        as("alternate-identity", get("/api/v1/accounts/me")).andExpect(status().isBadRequest());
        as("alternate-identity", put(profile).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Alterado\"}"))
                .andExpect(status().isBadRequest());
        as("profile-owner", get("/api/v1/accounts/me")).andExpect(jsonPath("$.name").value("Original"));
    }

    @Test
    void rejectsNoncanonicalMembershipIdentityWithoutChangingProjectScope() throws Exception {
        var uid = "membership-member";
        when(identity.verify("member")).thenReturn(new Actor(uid, Role.COLLABORATOR));
        when(identity.verify("alternate-identity")).thenReturn(new Actor(uid + "/", Role.COLLABORATOR));
        var id = "membership-scope";
        var project = PATH + "/" + id;
        asAdmin(post(PATH).contentType(MediaType.APPLICATION_JSON).content(DATA.replace("ev4-test", id)))
                .andExpect(status().isCreated());
        asAdmin(put(project + "/assignments/" + uid).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigned\":true}")).andExpect(status().isNoContent());
        as("member", get(project)).andExpect(status().isOk());
        as("alternate-identity", get(project)).andExpect(status().isNotFound());
    }

    @Test
    void worklogKeepsOriginalUidsForProfilesWithTheSameFinalSegment() throws Exception {
        var id = "participant-uids";
        var nestedUid = "partners/acme/member";
        when(identity.verify("nested")).thenReturn(new Actor(nestedUid, Role.ADMIN));
        when(identity.verify("flat")).thenReturn(new Actor("member", Role.ADMIN));
        asAdmin(post(PATH).contentType(MediaType.APPLICATION_JSON).content(DATA.replace("ev4-test", id)))
                .andExpect(status().isCreated());
        var today = java.time.LocalDate.now(java.time.ZoneId.of("America/Santiago"));
        var monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        var entry = """
                {"taskId":"general-%s","minutes":1,"date":"%s","note":"participant"}
                """.formatted(id, monday);
        for (var token : java.util.List.of("nested", "flat")) {
            as(token, put("/api/v1/accounts/me/profile").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"" + token + "\"}")).andExpect(status().isOk());
            as(token, put(PATH + "/" + id + "/entries/" + token).contentType(MediaType.APPLICATION_JSON).content(entry))
                    .andExpect(status().isOk());
        }
        asAdmin(get(PATH + "/" + id + "/worklog")).andExpect(status().isOk())
                .andExpect(jsonPath("$.entries.length()").value(2))
                .andExpect(jsonPath("$.participants['partners/acme/member']").value("nested"))
                .andExpect(jsonPath("$.participants.member").value("flat"));
    }

    @Test
    void directoryAndAdministrativeOperationsRequireAdmin() throws Exception {
        var directoryAccount = new FirebaseIdentity.DirectoryAccount("member", "Member", "member@example.test",
                Role.COLLABORATOR, true, false);
        when(identity.accounts("member", null)).thenReturn(new FirebaseIdentity.AccountPage(java.util.List.of(directoryAccount), "next"));
        var project = PATH + "/admin-test";
        var role = "/api/v1/accounts/member/role";
        var assignments = "/api/v1/accounts/member/assignments";
        var change = project + "/assignments/member";
        mvc.perform(get("/api/v1/accounts")).andExpect(status().isUnauthorized());
        as("unverified", get("/api/v1/accounts")).andExpect(status().isForbidden());
        for (String nonAdmin : java.util.List.of("manager", "member", "supervisor")) {
            as(nonAdmin, get("/api/v1/accounts")).andExpect(status().isForbidden());
            as(nonAdmin, get(assignments)).andExpect(status().isForbidden());
            as(nonAdmin, put(role).contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}"))
                    .andExpect(status().isForbidden());
            for (boolean assigned : new boolean[]{true, false}) {
                as(nonAdmin, put(change).contentType(MediaType.APPLICATION_JSON).content("{\"assigned\":" + assigned + "}"))
                        .andExpect(status().isForbidden());
            }
        }
        verify(identity, never()).accounts(any(), any());
        verify(identity, never()).setRole(any(), any());
        verify(identity, never()).directoryAccount(any());
        asAdmin(get("/api/v1/accounts").param("q", "  MEMBER ")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.users[0].uid").value("member"))
                .andExpect(jsonPath("$.users[0].customClaims").doesNotExist())
                .andExpect(jsonPath("$.nextCursor").value("next"));
        asAdmin(get("/api/v1/accounts").param("q", "x".repeat(255))).andExpect(status().isBadRequest());
        asAdmin(put("/api/v1/accounts/admin/role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\":\"COLLABORATOR\"}")).andExpect(status().isBadRequest());
        asAdmin(put(role).contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"SUPERVISOR\"}"))
                .andExpect(status().isNoContent());
        verify(identity).setRole("member", Role.SUPERVISOR);
        asAdmin(post(PATH).contentType(MediaType.APPLICATION_JSON).content(DATA.replace("ev4-test", "admin-test")))
                .andExpect(status().isCreated());
        asAdmin(put(project + "/assignments/disabled").contentType(MediaType.APPLICATION_JSON).content("{\"assigned\":true}"))
                .andExpect(status().isConflict());
        asAdmin(put(change).contentType(MediaType.APPLICATION_JSON).content("{\"assigned\":true}")).andExpect(status().isNoContent());
        asAdmin(get(assignments)).andExpect(status().isOk()).andExpect(jsonPath("$.projectIds[0]").value("admin-test"));
        asAdmin(delete(project)).andExpect(status().isNoContent());
        asAdmin(put(change).contentType(MediaType.APPLICATION_JSON).content("{\"assigned\":false}")).andExpect(status().isNoContent());
        asAdmin(get(assignments)).andExpect(status().isOk()).andExpect(jsonPath("$.projectIds").isEmpty());
    }

    @Test
    void authenticatesThenFiltersAssignmentsAndRestrictsEdits() throws Exception {
        var id = "auth-scope-test";
        var project = DATA.replace("ev4-test", id);
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        as("invalid", get(PATH)).andExpect(status().isUnauthorized());
        as("unverified", get(PATH)).andExpect(status().isForbidden());
        as("member", post(PATH).contentType(MediaType.APPLICATION_JSON).content(project)).andExpect(status().isForbidden());
        asAdmin(post(PATH).contentType(MediaType.APPLICATION_JSON).content(project)).andExpect(status().isCreated());
        as("member", get(PATH + "/" + id)).andExpect(status().isNotFound());
        for (String user : java.util.List.of("member", "manager", "supervisor")) {
            asAdmin(put(PATH + "/" + id + "/assignments/" + user)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"assigned\":true}")).andExpect(status().isNoContent());
            as(user, get(PATH + "/" + id)).andExpect(status().isOk());
        }
        as("supervisor", put(PATH + "/" + id).contentType(MediaType.APPLICATION_JSON).content(project))
                .andExpect(status().isForbidden());
        as("manager", put(PATH + "/" + id).contentType(MediaType.APPLICATION_JSON).content(project.replace("Atlas", "Cambio")))
                .andExpect(status().isForbidden());
        as("manager", put(PATH + "/" + id).contentType(MediaType.APPLICATION_JSON).content(project.replace("false", "true")))
                .andExpect(status().isConflict());
        var today = java.time.LocalDate.now(java.time.ZoneId.of("America/Santiago"));
        var day = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
        var entry = """
                {"taskId":"general-%s","minutes":120,"date":"%s","note":"integration"}
                """.formatted(id, day);
        var timeUrl = PATH + "/" + id + "/entries/test-time";
        for (int attempts = 0; attempts < 2; attempts++) {
            as("member", put(timeUrl).contentType(MediaType.APPLICATION_JSON).content(entry))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value("member"));
        }
        as("supervisor", get(PATH + "/" + id + "/worklog")).andExpect(status().isOk())
                .andExpect(jsonPath("$.project.registeredMinutes").value(120))
                .andExpect(jsonPath("$.entries.length()").value(1))
                .andExpect(jsonPath("$.participants.member").doesNotExist());
        as("member", put("/api/v1/accounts/me/profile").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Participante de prueba\"}")).andExpect(status().isOk());
        as("supervisor", get(PATH + "/" + id + "/worklog")).andExpect(status().isOk())
                .andExpect(jsonPath("$.entries.length()").value(1))
                .andExpect(jsonPath("$.participants.member").value("Participante de prueba"));
        as("manager", put(PATH + "/" + id).contentType(MediaType.APPLICATION_JSON).content(project.replace("false", "true")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.isCompleted").value(true));
        asAdmin(put(PATH + "/" + id + "/assignments/member")
                .contentType(MediaType.APPLICATION_JSON).content("{\"assigned\":false}")).andExpect(status().isNoContent());
        as("member", get(PATH)).andExpect(jsonPath("$").isEmpty());
        as("member", put("/api/v1/accounts/member/role").contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isForbidden());
    }
}
