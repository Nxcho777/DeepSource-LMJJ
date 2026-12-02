package cl.duoc.deepsource.tasks;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class TaskController {
    private static final Logger LOG = LoggerFactory.getLogger(TaskController.class);
    private final TaskRepository repository;
    private final ProjectsClient projects;
    private final SupabaseTasksClient supabase;

    TaskController(TaskRepository repository, ProjectsClient projects,
                   SupabaseTasksClient supabase) {
        this.repository = repository;
        this.projects = projects;
        this.supabase = supabase;
    }

    @GetMapping("/api/v1/tasks")
    List<Dto> listAll(@RequestParam(defaultValue = "false") boolean includeArchived) {
        return supabase.list(null, includeArchived);
    }

    @GetMapping("/api/v1/projects/{projectId}/tasks")
    List<Dto> list(@PathVariable String projectId,
                   @RequestParam(defaultValue = "false") boolean includeArchived) {
        return supabase.list(projectId, includeArchived);
    }

    @GetMapping("/api/v1/projects/{projectId}/tasks/{id}")
    Dto get(@PathVariable String projectId, @PathVariable String id) {
        return supabase.get(projectId, id);
    }
    @PostMapping("/api/v1/projects/{projectId}/tasks")
    @ResponseStatus(HttpStatus.CREATED)
    Dto create(@PathVariable String projectId, @RequestBody Dto request) {
        validate(request);
        projects.requireActive(projectId);

        var task = new Dto(
                request.id(),
                projectId,
                request.name().trim(),
                request.description().trim(),
                request.estimatedMinutes(),
                false
        );
        return supabase.create(task);
    }
    @PutMapping("/api/v1/projects/{projectId}/tasks/{id}")
    Dto update(@PathVariable String projectId, @PathVariable String id,
               @RequestBody Dto request) {
        validate(request);
        if (!id.equals(request.id())) {
            throw error(HttpStatus.BAD_REQUEST, "ID does not match path");
        }

        var task = supabase.get(projectId, id);
        if (Boolean.TRUE.equals(task.archived())) {
            throw error(HttpStatus.CONFLICT, "Record is archived");
        }

        projects.requireActive(projectId);
        return supabase.update(projectId, id, request);
    }

    @DeleteMapping("/api/v1/projects/{projectId}/tasks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String projectId, @PathVariable String id) {
        supabase.archive(projectId, id);
        LOG.info("DELETE /api/v1/projects/{projectId}/tasks/{id}");
    }

    private TaskRow find(String projectId, String id) {
        return repository.findById(id)
                .filter(row -> row.projectId.equals(projectId))
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Record not found"));
    }

    private static void validate(Dto dto) {
        if (dto.id() == null || !dto.id().matches("[a-zA-Z0-9-]{1,80}")
                || !validText(dto.name(), 255) || dto.description() == null || dto.description().length() > 4000
                || !validMinutes(dto.estimatedMinutes())) {
            throw error(HttpStatus.BAD_REQUEST, "Invalid catalog fields");
        }
    }

    private static boolean validText(String value, int max) {
        return value != null && !value.isBlank() && value.length() <= max;
    }

    private static boolean validMinutes(Integer value) {
        return value != null && value > 0 && value <= 6_000_000;
    }

    private static void apply(TaskRow row, Dto request) {
        row.name = request.name().trim();
        row.description = request.description().trim();
        row.estimatedMinutes = request.estimatedMinutes();
    }

    private static Dto dto(TaskRow row) {
        return new Dto(row.id, row.projectId, row.name, row.description, row.estimatedMinutes, row.archived);
    }

    private static ResponseStatusException error(HttpStatus status, String reason) {
        return new ResponseStatusException(status, reason);
    }

    record Dto(String id, String projectId, String name, String description, Integer estimatedMinutes, Boolean archived) {}
}
