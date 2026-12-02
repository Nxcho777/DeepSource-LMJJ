package cl.duoc.deepsource.tasks;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;
@Component
class SupabaseTasksClient {
    private final RestClient client;

    SupabaseTasksClient(
            @Value("${supabase.url}") String url,
            @Value("${supabase.secret-key}") String key) {
        client = RestClient.builder()
                .baseUrl(url)
                .defaultHeader("apikey", key)
                .build();
    }

    List<TaskController.Dto> list(String projectId, boolean includeArchived) {
        return client.get()
                .uri(uri -> {
                    uri.path("/rest/v1/tasks").queryParam("order", "id.asc");
                    if (projectId != null) {
                        uri.queryParam("projectId", "eq." + projectId);
                    }
                    if (!includeArchived) {
                        uri.queryParam("archived", "eq.false");
                    }
                    return uri.build();
                })
                .retrieve()
                .body(new ParameterizedTypeReference<List<TaskController.Dto>>() {});
    }
    TaskController.Dto create(TaskController.Dto task) {
        try {
            return client.post()
                    .uri("/rest/v1/tasks")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Prefer", "return=representation")
                    .header("Accept", "application/vnd.pgrst.object+json")
                    .body(task)
                    .retrieve()
                    .body(TaskController.Dto.class);
        } catch (HttpClientErrorException.Conflict error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Task could not be created");
        }
    }
    TaskController.Dto get(String projectId, String id) {
        List<TaskController.Dto> tasks = client.get()
                .uri(uri -> uri.path("/rest/v1/tasks")
                        .queryParam("projectId", "eq." + projectId)
                        .queryParam("id", "eq." + id)
                        .build())
                .retrieve()
                .body(new ParameterizedTypeReference<List<TaskController.Dto>>() {});

        return tasks.stream()
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Task not found"));
    }
    TaskController.Dto update(String projectId, String id, TaskController.Dto task) {
        List<TaskController.Dto> updated = client.patch()
                .uri(uri -> uri.path("/rest/v1/tasks")
                        .queryParam("projectId", "eq." + projectId)
                        .queryParam("id", "eq." + id)
                        .queryParam("archived", "eq.false")
                        .build())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Prefer", "return=representation")
                .body(Map.of(
                        "name", task.name().trim(),
                        "description", task.description().trim(),
                        "estimatedMinutes", task.estimatedMinutes()
                ))
                .retrieve()
                .body(new ParameterizedTypeReference<List<TaskController.Dto>>() {});

        if (updated.isEmpty()) {
            get(projectId, id); // Devuelve 404 si la tarea no existe.
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Record is archived");
        }

        return updated.get(0);
    }
    void archive(String projectId, String id) {
        List<TaskController.Dto> archived = client.patch()
                .uri(uri -> uri.path("/rest/v1/tasks")
                        .queryParam("projectId", "eq." + projectId)
                        .queryParam("id", "eq." + id)
                        .build())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Prefer", "return=representation")
                .body(Map.of("archived", true))
                .retrieve()
                .body(new ParameterizedTypeReference<List<TaskController.Dto>>() {});

        if (archived.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Task not found");
        }
    }
}