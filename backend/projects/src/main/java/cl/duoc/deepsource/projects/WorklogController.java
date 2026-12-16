package cl.duoc.deepsource.projects;

import cl.duoc.deepsource.security.Actor;
import cl.duoc.deepsource.security.BusinessStore;
import cl.duoc.deepsource.security.Role;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import static cl.duoc.deepsource.projects.ProjectController.error;
import static cl.duoc.deepsource.security.BusinessStore.*;

@RestController
class WorklogController {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("America/Santiago");
    private static final int PROFILE_READ_BATCH = 100;
    private final BusinessStore store;

    WorklogController(BusinessStore store) { this.store = store; }

    @GetMapping("/api/v1/projects/{projectId}/worklog")
    Snapshot read(@PathVariable String projectId) {
        var actor = Actor.current();
        var entries = store.project(projectId).collection("entries");
        return store.transaction(tx -> {
            var project = store.readProject(tx, actor, projectId);
            var query = entries.orderBy("date", com.google.cloud.firestore.Query.Direction.DESCENDING);
            if (actor.role() == Role.COLLABORATOR) query = query.whereEqualTo("uid", actor.uid());
            var rows = tx.get(query).get().getDocuments().stream().map(WorklogController::entry).toList();
            var names = new HashMap<String, String>();
            var uidsByProfile = new HashMap<DocumentReference, List<String>>();
            var profileCollection = store.profiles();
            rows.stream().map(Entry::userId).distinct().forEach(uid ->
                    uidsByProfile.computeIfAbsent(profileCollection.document(uid), ref -> new ArrayList<>()).add(uid));
            var profiles = new ArrayList<>(uidsByProfile.keySet());
            for (int start = 0; start < profiles.size(); start += PROFILE_READ_BATCH) {
                var refs = profiles.subList(start, Math.min(start + PROFILE_READ_BATCH, profiles.size()));
                for (var profile : tx.getAll(refs.toArray(DocumentReference[]::new)).get()) {
                    var name = profile.exists() ? profile.getString("name") : null;
                    if (name != null && !name.isBlank()) {
                        for (var uid : uidsByProfile.get(profile.getReference())) names.put(uid, name);
                    }
                }
            }
            return new Snapshot(ProjectController.dto(project), rows, names);
        });
    }

    @PutMapping("/api/v1/projects/{projectId}/entries/{entryId}")
    Entry register(@PathVariable String projectId, @PathVariable String entryId, @RequestBody EntryRequest input) {
        var actor = Actor.current();
        if (actor.role() == Role.SUPERVISOR) throw error(HttpStatus.FORBIDDEN, "Read-only role");
        resourceId(input.taskId());
        resourceId(entryId);
        if (input.minutes() == null || input.minutes() < 1 || input.minutes() > 1440
                || input.note() == null || input.note().length() > 2000 || input.date() == null) {
            throw error(HttpStatus.BAD_REQUEST, "Invalid time entry");
        }
        LocalDate date;
        try { date = LocalDate.parse(input.date()); }
        catch (java.time.format.DateTimeParseException failure) { throw error(HttpStatus.BAD_REQUEST, "Invalid date"); }
        var ref = store.project(projectId).collection("entries").document(entryId);
        var value = new Entry(entryId, projectId, input.taskId(), actor.uid(), input.minutes(), date.toString(), input.note().trim());
        return store.transaction(tx -> {
            var project = store.readProject(tx, actor, projectId);
            var existing = tx.get(ref).get();
            if (existing.exists()) {
                if (!entry(existing).equals(value)) throw error(HttpStatus.CONFLICT, "Entry ID already used");
                return value;
            }
            validateDate(date, LocalDate.now(Clock.system(BUSINESS_ZONE)));
            var task = tx.get(store.task(value.taskId())).get();
            if (!task.exists() || !Objects.equals(task.getString("projectId"), projectId)) throw missing();
            if (flag(project, "archived") || flag(project, "isCompleted") || flag(task, "archived")) {
                throw error(HttpStatus.CONFLICT, "Project or task is closed");
            }
            long registered = number(project, "registeredMinutes") + (long) value.minutes();
            if (registered > Integer.MAX_VALUE) throw error(HttpStatus.CONFLICT, "Time total exceeded");
            tx.create(ref, Map.of("projectId", projectId, "taskId", value.taskId(), "uid", value.userId(),
                    "minutes", value.minutes(), "date", value.date(), "note", value.note()));
            tx.update(store.project(projectId), "registeredMinutes", registered);
            return value;
        });
    }

    static void validateDate(LocalDate date, LocalDate today) {
        var earliest = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1);
        if (date.isBefore(earliest) || date.isAfter(today) || date.getDayOfWeek().getValue() > 5) {
            throw error(HttpStatus.BAD_REQUEST, "Date outside the registration window");
        }
    }

    private static Entry entry(DocumentSnapshot row) {
        return new Entry(row.getId(), row.getString("projectId"), row.getString("taskId"), row.getString("uid"),
                number(row, "minutes"), row.getString("date"), row.getString("note"));
    }

    record EntryRequest(String taskId, Integer minutes, String date, String note) {}
    record Entry(String id, String projectId, String taskId, String userId, int minutes, String date, String note) {}
    record Snapshot(ProjectController.Dto project, List<Entry> entries, Map<String, String> participants) {}
}
