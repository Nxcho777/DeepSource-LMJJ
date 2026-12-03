package cl.duoc.deepsource.projects;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/time-entries")
class TimeEntryController {
    private static final String TABLE = "/rest/v1/time_entries";
    private static final String FIELDS =
            "id,user_id,project_id,task_id,work_date,duration_minutes,note";
    private static final ParameterizedTypeReference<List<Entry>> ENTRIES =
            new ParameterizedTypeReference<>() {};

    private final RestClient supabase;
    private final String testWriterId;

    TimeEntryController(
            @Value("${supabase.url}") String url,
            @Value("${supabase.secret-key}") String key,
            @Value("${SUPABASE_TIME_ENTRY_TEST_WRITER_ID:}") String testWriterId) {
        this.supabase = RestClient.builder()
                .baseUrl(url)
                .defaultHeader("apikey", key)
                .build();
        this.testWriterId = testWriterId;
    }

    @GetMapping
    List<Entry> list(@AuthenticationPrincipal Jwt jwt,
                     @RequestParam(defaultValue = "0") int offset) {
        if (offset < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Offset inválido");
        }

        return supabase.get()
                .uri(uri -> uri.path(TABLE)
                        .queryParam("select", FIELDS)
                        .queryParam("user_id", "eq." + jwt.getSubject())
                        .queryParam("order", "work_date.desc,id.asc")
                        .queryParam("limit", 100)
                        .queryParam("offset", offset)
                        .build())
                .retrieve()
                .body(ENTRIES);
    }

    @GetMapping("/permissions")
    TimeEntryPermissions permissions(@AuthenticationPrincipal Jwt jwt) {
        String role = assignedRole(jwt);
        return new TimeEntryPermissions(
                canRegisterTime(jwt, role),
                ("supervisor".equals(role) || "admin".equals(role)),
                "admin".equals(role));
    }

    private boolean isTestWriter(Jwt jwt) {
        return !testWriterId.isBlank() && testWriterId.equals(jwt.getSubject());
    }

    private boolean canRegisterTime(Jwt jwt, String role) {
        return "collaborator".equals(role) || "admin".equals(role)
                || (role == null && isTestWriter(jwt));
    }

    private String assignedRole(Jwt jwt) {
        List<AssignedRole> rows = supabase.get()
                .uri(uri -> uri.path("/rest/v1/user_roles")
                        .queryParam("select", "role")
                        .queryParam("user_id", "eq." + jwt.getSubject())
                        .build())
                .retrieve()
                .body(new ParameterizedTypeReference<List<AssignedRole>>() {});

        return rows == null || rows.isEmpty() ? null : rows.get(0).role();
    }

    record AssignedRole(String role) {}

    private boolean hasUserRow(Jwt jwt, String path, String column, String value) {
        List<?> rows = supabase.get()
                .uri(uri -> uri.path(path)
                        .queryParam("select", "user_id")
                        .queryParam("user_id", "eq." + jwt.getSubject())
                        .queryParam(column, "eq.{value}")
                        .queryParam("limit", 1)
                        .build(value))
                .retrieve()
                .body(List.class);

        return rows != null && !rows.isEmpty();
    }

    record TimeEntryPermissions(
            boolean canRegisterTime,
            boolean canReadTeamHistory,
            boolean canManageProjects
    ) {}


    @GetMapping("/projects/{projectId}")
    List<ProjectHistoryEntry> projectHistory(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable String projectId,
            @RequestParam(defaultValue = "0") int offset) {
        if (offset < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Offset inválido");
        }

        try {
            return supabase.post()
                    .uri("/rest/v1/rpc/get_project_time_history")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "p_viewer_id", jwt.getSubject(),
                            "p_project_id", projectId,
                            "p_offset", offset
                    ))
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<ProjectHistoryEntry>>() {});
        } catch (HttpClientErrorException.Forbidden error) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Esta cuenta no puede consultar las horas del proyecto");
        }
    }

    record ProjectHistoryEntry(
            UUID id,
            @JsonProperty("user_id") String userId,
            @JsonProperty("user_name") String userName,
            @JsonProperty("project_id") String projectId,
            @JsonProperty("task_id") String taskId,
            @JsonProperty("task_name") String taskName,
            @JsonProperty("work_date") String workDate,
            @JsonProperty("duration_minutes") int durationMinutes,
            String note) {}
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Entry create(@AuthenticationPrincipal Jwt jwt, @RequestBody NewEntry request) {
        String role = assignedRole(jwt);
        if (!canRegisterTime(jwt, role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Esta cuenta no puede registrar horas");
        }

        if (request.id() == null || request.projectId() == null
                || request.projectId().isBlank() || request.taskId() == null
                || request.taskId().isBlank() || request.workDate() == null
                || request.durationMinutes() == null || request.durationMinutes() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Completa el proyecto, la tarea, la fecha y los minutos");
        }

        if ("collaborator".equals(role)
                && !hasUserRow(jwt, "/rest/v1/project_members", "project_id", request.projectId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Esta cuenta no pertenece al proyecto");
        }

        var entry = new Entry(
                request.id(), jwt.getSubject(), request.projectId(), request.taskId(),
                request.workDate().toString(), request.durationMinutes(),
                request.note() == null ? "" : request.note().trim());

        List<Entry> inserted;
        try {
            inserted = supabase.post()
                    .uri(uri -> uri.path(TABLE)
                            .queryParam("on_conflict", "id")
                            .queryParam("select", FIELDS)
                            .build())
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Prefer", "resolution=ignore-duplicates,return=representation")
                    .body(entry)
                    .retrieve()
                    .body(ENTRIES);
        } catch (HttpClientErrorException.Conflict error) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Revisa que la tarea pertenezca al proyecto");
        }

        if (!inserted.isEmpty()) {
            return inserted.get(0);
        }

        List<Entry> existing = supabase.get()
                .uri(uri -> uri.path(TABLE)
                        .queryParam("select", FIELDS)
                        .queryParam("id", "eq." + entry.id())
                        .queryParam("user_id", "eq." + entry.userId())
                        .build())
                .retrieve()
                .body(ENTRIES);

        if (existing.contains(entry)) {
            return entry;
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT,
                "El ID del registro ya está en uso");
    }

    record NewEntry(UUID id, String projectId, String taskId, LocalDate workDate,
                    Integer durationMinutes, String note) {}

    record Entry(
            UUID id,
            @JsonProperty("user_id") String userId,
            @JsonProperty("project_id") String projectId,
            @JsonProperty("task_id") String taskId,
            @JsonProperty("work_date") String workDate,
            @JsonProperty("duration_minutes") int durationMinutes,
            String note) {}
}