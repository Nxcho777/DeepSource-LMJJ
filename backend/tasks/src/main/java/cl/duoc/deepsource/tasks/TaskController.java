package cl.duoc.deepsource.tasks;

import cl.duoc.deepsource.security.Actor;
import cl.duoc.deepsource.security.ApiSecurity;
import jakarta.servlet.http.HttpServletRequest;
import cl.duoc.deepsource.security.BusinessStore;
import cl.duoc.deepsource.security.TaskFields;
import cl.duoc.deepsource.security.WorkspacePush;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Transaction;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static cl.duoc.deepsource.security.BusinessStore.*;

@RestController
class TaskController {
    private final BusinessStore store;

    private final WorkspacePush push;

    TaskController(BusinessStore store, WorkspacePush push) {
        this.store = store;
        this.push = push;
    }

    @GetMapping("/api/v1/tasks")
    List<Dto> listAll(@RequestParam(defaultValue = "false") boolean includeArchived) {
        var actor = Actor.current();
        Stream<? extends DocumentSnapshot> rows = actor.admin()
                ? await(store.tasks().get()).getDocuments().stream()
                : store.visibleProjects(actor, true).stream().flatMap(project -> store.transaction(tx -> {
                    try {
                        store.readProject(tx, actor, project.getId());
                    } catch (ResponseStatusException failure) {
                        if (failure.getStatusCode() == HttpStatus.NOT_FOUND) return Stream.<DocumentSnapshot>empty();
                        throw failure;
                    }
                    return tx.get(store.tasks().whereEqualTo("projectId", project.getId())).get().getDocuments().stream();
                }));
        return rows.filter(row -> includeArchived || !flag(row, "archived"))
                .sorted(Comparator.comparing(DocumentSnapshot::getId)).map(TaskController::dto).toList();
    }

    @GetMapping("/api/v1/projects/{projectId}/tasks")
    List<Dto> list(@PathVariable String projectId, @RequestParam(defaultValue = "false") boolean includeArchived) {
        var actor = Actor.current();
        return store.transaction(tx -> {
            store.readProject(tx, actor, projectId);
            return tx.get(store.tasks().whereEqualTo("projectId", projectId)).get().getDocuments().stream()
                    .filter(row -> includeArchived || !flag(row, "archived"))
                    .sorted(Comparator.comparing(DocumentSnapshot::getId)).map(TaskController::dto).toList();
        });
    }

    @GetMapping("/api/v1/projects/{projectId}/tasks/{id}")
    Dto get(@PathVariable String projectId, @PathVariable String id) {
        var actor = Actor.current();
        return store.transaction(tx -> {
            store.readProject(tx, actor, projectId);
            return dto(find(tx, projectId, id));
        });
    }

    @PostMapping("/api/v1/projects/{projectId}/tasks")
    @ResponseStatus(HttpStatus.CREATED)
    Dto create(@PathVariable String projectId, @RequestBody Dto request, HttpServletRequest http) {
        var actor = Actor.current();
        actor.requireCatalogEditor();
        var task = validate(projectId, request);
        var result = store.transaction(tx -> {
            active(store.readProject(tx, actor, projectId));
            var ref = store.task(request.id());
            if (tx.get(ref).get().exists()) throw error(HttpStatus.CONFLICT, "ID already exists");
            tx.create(ref, task.document(projectId));
            return dto(task, projectId);
        });
        ApiSecurity.createdResource(http, result.id());
        push.catalogUpdated(projectId, actor.uid());
        return result;
    }

    @PutMapping("/api/v1/projects/{projectId}/tasks/{id}")
    Dto update(@PathVariable String projectId, @PathVariable String id, @RequestBody Dto request) {
        var actor = Actor.current();
        actor.requireCatalogEditor();
        var task = validate(projectId, request);
        if (!id.equals(request.id())) throw error(HttpStatus.BAD_REQUEST, "ID does not match path");
        var result = store.transaction(tx -> {
            active(store.readProject(tx, actor, projectId));
            if (flag(find(tx, projectId, id), "archived")) throw error(HttpStatus.CONFLICT, "Record is archived");
            tx.set(store.task(id), task.document(projectId));
            return dto(task, projectId);
        });
        push.catalogUpdated(projectId, actor.uid());
        return result;
    }

    @DeleteMapping("/api/v1/projects/{projectId}/tasks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String projectId, @PathVariable String id) {
        var actor = Actor.current();
        actor.requireCatalogEditor();
        store.transaction(tx -> {
            requireNotArchived(store.readProject(tx, actor, projectId));
            find(tx, projectId, id);
            tx.update(store.task(id), "archived", true);
            return null;
        });
        push.catalogUpdated(projectId, actor.uid());
    }

    private DocumentSnapshot find(Transaction tx, String projectId, String id) throws Exception {
        var row = tx.get(store.task(id)).get();
        if (!row.exists() || !projectId.equals(row.getString("projectId"))) throw missing();
        return row;
    }

    private static void active(DocumentSnapshot project) {
        requireNotArchived(project);
        if (flag(project, "isCompleted")) {
            throw error(HttpStatus.CONFLICT, "Project is closed");
        }
    }

    private static void requireNotArchived(DocumentSnapshot project) {
        if (flag(project, "archived")) {
            throw error(HttpStatus.CONFLICT, "Project is closed");
        }
    }

    private static TaskFields validate(String projectId, Dto request) {
        if (!projectId.equals(request.projectId())) {
            throw error(HttpStatus.BAD_REQUEST, "Invalid catalog fields");
        }
        return new TaskFields(request.id(), request.name(), request.description(), request.estimatedMinutes()).validated();
    }

    private static Dto dto(TaskFields task, String projectId) {
        return new Dto(task.id(), projectId, task.name(), task.description(), task.estimatedMinutes(), false);
    }

    private static Dto dto(DocumentSnapshot row) {
        return new Dto(row.getId(), row.getString("projectId"), row.getString("name"), row.getString("description"),
                number(row, "estimatedMinutes"), flag(row, "archived"));
    }

    private static ResponseStatusException error(HttpStatus status, String reason) {
        return new ResponseStatusException(status, reason);
    }

    record Dto(String id, String projectId, String name, String description, Integer estimatedMinutes, Boolean archived) {}
}
