package cl.duoc.deepsource.security;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public record TaskFields(String id, String name, String description, Integer estimatedMinutes) {
    public TaskFields validated() {
        BusinessStore.resourceId(id);
        if (name == null || name.isBlank() || name.length() > 255 || description == null
                || description.length() > 4000 || estimatedMinutes == null
                || estimatedMinutes < 1 || estimatedMinutes > 6_000_000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid catalog fields");
        }
        return new TaskFields(id, name.trim(), description.trim(), estimatedMinutes);
    }

    public Map<String, Object> document(String projectId) {
        return Map.of("projectId", projectId, "name", name, "description", description,
                "estimatedMinutes", estimatedMinutes, "archived", false);
    }
}
