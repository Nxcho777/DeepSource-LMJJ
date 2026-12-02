package cl.duoc.deepsource.projects;


import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
@RestController
class ProjectController {
    private static final Logger LOG = LoggerFactory.getLogger(ProjectController.class);
    private final ProjectRepository repository;
    private final SupabaseProjectsClient supabase;

    ProjectController(ProjectRepository repository, SupabaseProjectsClient supabase) {
        this.repository = repository;
        this.supabase = supabase;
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
    Dto create(@RequestBody Dto request) {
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
    Dto update(@PathVariable String id, @RequestBody Dto request) {
        validate(request);
        if (!id.equals(request.id())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ID does not match path");
        }
        return supabase.update(id, request);
    }

    @DeleteMapping("/api/v1/projects/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String id) {
        supabase.archive(id);
        LOG.info("DELETE /api/v1/projects/{id}");
    }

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
