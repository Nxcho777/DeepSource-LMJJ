package cl.duoc.deepsource.projects;

import cl.duoc.deepsource.security.Actor;
import cl.duoc.deepsource.security.ApiSecurity;
import jakarta.servlet.http.HttpServletRequest;
import cl.duoc.deepsource.security.BusinessStore;
import cl.duoc.deepsource.security.TaskFields;
import cl.duoc.deepsource.security.WorkspacePush;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static cl.duoc.deepsource.security.BusinessStore.*;

@RestController
class ProjectController {
    private static final int MAX_INITIAL_TASKS = 100;
    private static final String CREATION_FINGERPRINT = "initialCreationFingerprint";
    private final BusinessStore store;

    private final WorkspacePush push;

    ProjectController(BusinessStore store, WorkspacePush push) {
        this.store = store;
        this.push = push;
    }

    @GetMapping("/api/v1/projects")
    List<Dto> list(@RequestParam(defaultValue = "false") boolean includeArchived) {
        return store.visibleProjects(Actor.current(), includeArchived).stream()
                .sorted(Comparator.comparing(DocumentSnapshot::getId)).map(ProjectController::dto).toList();
    }

    @GetMapping("/api/v1/projects/{id}")
    Dto get(@PathVariable String id) {
        var actor = Actor.current();
        return store.transaction(tx -> dto(store.readProject(tx, actor, id)));
    }

    @PostMapping("/api/v1/projects")
    @ResponseStatus(HttpStatus.CREATED)
    Dto create(@RequestBody Dto request, HttpServletRequest http) {
        Actor.current().requireAdmin();
        return create(request, List.of(), null, http);
    }

    @PostMapping("/api/v1/projects/with-initial-tasks")
    @ResponseStatus(HttpStatus.CREATED)
    Dto createWithTasks(@RequestBody CreateWithTasks request, HttpServletRequest http) {
        var actor = Actor.current();
        actor.requireAdmin();
        if (request.project() == null || request.tasks() == null || request.tasks().size() > MAX_INITIAL_TASKS) {
            throw error(HttpStatus.BAD_REQUEST, "Invalid initial task list");
        }
        var ids = new HashSet<String>();
        var tasks = request.tasks().stream().map(task -> {
            if (task == null || !ids.add(task.id())) {
                throw error(HttpStatus.BAD_REQUEST, "Invalid or duplicate task");
            }
            return task.validated();
        }).sorted(Comparator.comparing(TaskFields::id)).toList();
        return create(request.project(), tasks, actor.uid(), http);
    }

    private Dto create(Dto request, List<TaskFields> customTasks, String operator, HttpServletRequest http) {
        validate(request);
        if (request.isCompleted()) throw error(HttpStatus.BAD_REQUEST, "New project must be active");
        var initial = edited(request, 0, false, false);
        var tasks = customTasks.isEmpty() ? List.of(new TaskFields(generalId(initial.id()), "Trabajo general",
                "Tarea inicial del proyecto", initial.totalMinutes())) : customTasks;
        var fingerprint = operator == null ? null : creationFingerprint(operator, initial, tasks);
        var ref = store.project(initial.id());
        var taskRefs = tasks.stream().map(task -> store.task(task.id())).toArray(DocumentReference[]::new);
        var result = store.transaction(tx -> {
            var existing = tx.get(ref).get();
            if (existing.exists()) {
                if (fingerprint != null && fingerprint.equals(existing.getString(CREATION_FINGERPRINT))) {
                    return dto(existing);
                }
                throw error(HttpStatus.CONFLICT, "ID already exists");
            }
            if (tx.getAll(taskRefs).get().stream().anyMatch(DocumentSnapshot::exists)) {
                throw error(HttpStatus.CONFLICT, "Task ID already exists");
            }
            var projectFields = new HashMap<>(fields(initial));
            if (fingerprint != null) projectFields.put(CREATION_FINGERPRINT, fingerprint);
            tx.create(ref, projectFields);
            for (int i = 0; i < taskRefs.length; i++) {
                tx.create(taskRefs[i], tasks.get(i).document(initial.id()));
            }
            return initial;
        });
        ApiSecurity.createdResource(http, result.id());
        return result;
    }

    @PutMapping("/api/v1/projects/{id}")
    Dto update(@PathVariable String id, @RequestBody Dto request) {
        var actor = Actor.current();
        actor.requireCatalogEditor();
        validate(request);
        if (!id.equals(request.id())) throw error(HttpStatus.BAD_REQUEST, "ID does not match path");
        var result = store.transaction(tx -> {
            var current = dto(store.readProject(tx, actor, id));
            if (current.archived()) throw error(HttpStatus.CONFLICT, "Record is archived");
            if (!actor.admin() && (!sameDetails(request, current) || !request.isCompleted())) {
                throw error(HttpStatus.FORBIDDEN, "Only the project status can be changed");
            }
            if (!current.isCompleted() && request.isCompleted() && current.registeredMinutes() < request.totalMinutes()) {
                throw error(HttpStatus.CONFLICT, "Registered time is below the project estimate");
            }
            var next = edited(request, current.registeredMinutes(), current.isCompleted() || request.isCompleted(), false);
            tx.update(store.project(id), fields(next));
            return next;
        });
        push.catalogUpdated(id, actor.uid());
        return result;
    }

    @DeleteMapping("/api/v1/projects/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String id) {
        var actor = Actor.current();
        actor.requireAdmin();
        store.transaction(tx -> {
            store.readProject(tx, actor, id);
            tx.update(store.project(id), "archived", true);
            return null;
        });
        push.catalogUpdated(id, actor.uid());
    }

    private static boolean sameDetails(Dto left, Dto right) {
        return Objects.equals(left.name(), right.name()) && Objects.equals(left.client(), right.client())
                && Objects.equals(left.description(), right.description()) && Objects.equals(left.totalMinutes(), right.totalMinutes())
                && Objects.equals(left.iconIndex(), right.iconIndex());
    }

    private static void validate(Dto request) {
        resourceId(request.id());
        if (!text(request.name(), 255) || !text(request.client(), 255) || !text(request.description(), 4000)
                || request.totalMinutes() == null || request.totalMinutes() < 1 || request.totalMinutes() > 6_000_000
                || request.iconIndex() == null || request.iconIndex() < 0 || request.iconIndex() > 15
                || request.isCompleted() == null) throw error(HttpStatus.BAD_REQUEST, "Invalid catalog fields");
    }

    private static boolean text(String value, int max) { return value != null && !value.isBlank() && value.length() <= max; }

    private static Dto edited(Dto request, int minutes, boolean completed, boolean archived) {
        return new Dto(request.id(), request.name().trim(), request.description().trim(), request.client().trim(),
                request.totalMinutes(), request.iconIndex(), completed, archived, minutes);
    }

    private static Map<String, Object> fields(Dto dto) {
        return Map.of("name", dto.name(), "description", dto.description(), "client", dto.client(),
                "totalMinutes", dto.totalMinutes(), "iconIndex", dto.iconIndex(), "isCompleted", dto.isCompleted(),
                "archived", dto.archived(), "registeredMinutes", dto.registeredMinutes());
    }

    static Dto dto(DocumentSnapshot row) {
        return new Dto(row.getId(), row.getString("name"), row.getString("description"), row.getString("client"),
                number(row, "totalMinutes"), number(row, "iconIndex"), flag(row, "isCompleted"), flag(row, "archived"),
                number(row, "registeredMinutes"));
    }

    private static String generalId(String id) {
        return "general-" + (id.length() <= 72 ? id : UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8)));
    }

    private static String creationFingerprint(String operator, Dto project, List<TaskFields> tasks) {
        var payload = new StringBuilder();
        append(payload, "v1", operator, project.id(), project.name(), project.description(),
                project.client(), project.totalMinutes().toString(), project.iconIndex().toString());
        for (var task : tasks) {
            append(payload, task.id(), task.name(), task.description(), task.estimatedMinutes().toString());
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(payload.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void append(StringBuilder payload, String... fields) {
        for (String field : fields) payload.append(field.length()).append(':').append(field);
    }

    static ResponseStatusException error(HttpStatus status, String reason) { return new ResponseStatusException(status, reason); }

    record Dto(String id, String name, String description, String client, Integer totalMinutes, Integer iconIndex,
               Boolean isCompleted, Boolean archived, Integer registeredMinutes) {}

    record CreateWithTasks(Dto project, List<TaskFields> tasks) {}
}
