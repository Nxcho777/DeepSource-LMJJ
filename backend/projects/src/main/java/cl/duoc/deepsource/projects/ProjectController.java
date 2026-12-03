package cl.duoc.deepsource.projects;


import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.client.RestClient;
@RestController
class ProjectController {
    private static final Logger LOG = LoggerFactory.getLogger(ProjectController.class);
    private final ProjectRepository repository;
    private final SupabaseProjectsClient supabase;
    private final RestClient rolesClient;

    ProjectController(ProjectRepository repository, SupabaseProjectsClient supabase,
                      @Value("${supabase.url}") String url,
                      @Value("${supabase.secret-key}") String secretKey) {
        this.repository = repository;
        this.supabase = supabase;
        this.rolesClient = RestClient.builder().baseUrl(url)
                .defaultHeader("apikey", secretKey).build();
    }

    @GetMapping("/api/v1/projects")
    List<Dto> list(@RequestParam(defaultValue = "false") boolean includeArchived) {
        return supabase.list(includeArchived);
    }

    @GetMapping("/api/v1/projects/{id}")
    Dto get(@PathVariable String id) {
        return supabase.get(id);
    }
    @PostMapping("/api/v1/projects")
    @ResponseStatus(HttpStatus.CREATED)
    Dto create(@AuthenticationPrincipal Jwt jwt, @RequestBody Dto request) {
        requireAdmin(jwt);
        validate(request);
        var project = new Dto(
                request.id(),
                request.name().trim(),
                request.description().trim(),
                request.client().trim(),
                request.totalMinutes(),
                request.iconIndex(),
                request.isCompleted(),
                false
        );
        return supabase.create(project);
    }

    @PutMapping("/api/v1/projects/{id}")
    Dto update(@AuthenticationPrincipal Jwt jwt, @PathVariable String id, @RequestBody Dto request) {
        requireAdmin(jwt);
        validate(request);
        if (!id.equals(request.id())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ID does not match path");
        }
        Dto current = supabase.get(id);
        if (!Boolean.TRUE.equals(current.isCompleted()) && Boolean.TRUE.equals(request.isCompleted())) {
            int minutes = registeredMinutes(id);
            if (minutes < current.totalMinutes()) {
                throw error(HttpStatus.CONFLICT, "El proyecto aún no alcanza el 100% de sus horas");
            }
        }
        return supabase.update(id, request);
    }

    @DeleteMapping("/api/v1/projects/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        requireAdmin(jwt);
        supabase.archive(id);
        LOG.info("DELETE /api/v1/projects/{id}");
    }

    private void requireAdmin(Jwt jwt) {
        if (jwt == null) throw error(HttpStatus.UNAUTHORIZED, "Sesión requerida");
        List<AssignedRole> rows = rolesClient.get()
                .uri(uri -> uri.path("/rest/v1/user_roles")
                        .queryParam("select", "role")
                        .queryParam("user_id", "eq." + jwt.getSubject()).build())
                .retrieve().body(new ParameterizedTypeReference<List<AssignedRole>>() {});
        if (rows == null || rows.stream().noneMatch(r -> "admin".equals(r.role()))) {
            throw error(HttpStatus.FORBIDDEN, "Solo el administrador puede modificar proyectos");
        }
    }

    private int registeredMinutes(String projectId) {
        int total = 0;
        int offset = 0;
        while (true) {
            final int pageOffset = offset;
            List<DurationRow> rows = rolesClient.get()
                    .uri(uri -> uri.path("/rest/v1/time_entries")
                            .queryParam("select", "duration_minutes")
                            .queryParam("project_id", "eq." + projectId)
                            .queryParam("limit", 500)
                            .queryParam("offset", pageOffset).build())
                    .retrieve().body(new ParameterizedTypeReference<List<DurationRow>>() {});
            if (rows == null || rows.isEmpty()) break;
            for (DurationRow row : rows) total += row.duration_minutes();
            if (rows.size() < 500) break;
            offset += rows.size();
        }
        return total;
    }

    record AssignedRole(String role) {}
    record DurationRow(@com.fasterxml.jackson.annotation.JsonProperty("duration_minutes") int duration_minutes) {}

    private ProjectRow find(String id) {
        return repository.findById(id)
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Record not found"));
    }

    private static void validate(Dto dto) {
        if (dto.id() == null || !dto.id().matches("[a-zA-Z0-9-]{1,80}")
                || !validText(dto.name(), 255) || dto.description() == null || dto.description().length() > 4000
                || !validText(dto.client(), 255) || !validMinutes(dto.totalMinutes())
                || dto.iconIndex() == null || dto.iconIndex() < 0 || dto.iconIndex() > 15
                || dto.isCompleted() == null) {
            throw error(HttpStatus.BAD_REQUEST, "Invalid catalog fields");
        }
    }

    private static boolean validText(String value, int max) {
        return value != null && !value.isBlank() && value.length() <= max;
    }

    private static boolean validMinutes(Integer value) {
        return value != null && value > 0 && value <= 6_000_000;
    }

    private static void apply(ProjectRow row, Dto request) {
        row.name = request.name().trim();
        row.description = request.description().trim();
        row.client = request.client().trim();
        row.totalMinutes = request.totalMinutes();
        row.iconIndex = request.iconIndex();
        row.isCompleted = row.isCompleted || request.isCompleted();
    }

    private static Dto dto(ProjectRow row) {
        return new Dto(row.id, row.name, row.description, row.client, row.totalMinutes,
                row.iconIndex, row.isCompleted, row.archived);
    }

    private static ResponseStatusException error(HttpStatus status, String reason) {
        return new ResponseStatusException(status, reason);
    }

    record Dto(String id, String name, String description, String client, Integer totalMinutes,
               Integer iconIndex, Boolean isCompleted, Boolean archived) {}
}
