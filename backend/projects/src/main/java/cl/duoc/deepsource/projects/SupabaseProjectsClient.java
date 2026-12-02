package cl.duoc.deepsource.projects;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.server.ResponseStatusException;
import java.util.HashMap;
import java.util.Map;


@Component
class SupabaseProjectsClient {
    private final RestClient client;

    SupabaseProjectsClient(
            @Value("${supabase.url}") String url,
            @Value("${supabase.secret-key}") String key) {
        client = RestClient.builder()
                .baseUrl(url)
                .defaultHeader("apikey", key)
                .build();
    }

    List<ProjectController.Dto> list(boolean includeArchived) {
        return client.get()
                .uri(uri -> {
                    uri.path("/rest/v1/projects")
                            .queryParam("select", "*")
                            .queryParam("order", "id.asc");
                    if (!includeArchived) {
                        uri.queryParam("archived", "eq.false");
                    }
                    return uri.build();
                })
                .retrieve()
                .body(new ParameterizedTypeReference<List<ProjectController.Dto>>() {});
    }
    ProjectController.Dto create(ProjectController.Dto project) {
        try {
            return client.post()
                    .uri("/rest/v1/projects")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Prefer", "return=representation")
                    .header("Accept", "application/vnd.pgrst.object+json")
                    .body(project)
                    .retrieve()
                    .body(ProjectController.Dto.class);
        } catch (HttpClientErrorException.Conflict error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "ID already exists");
        }
    }

    ProjectController.Dto get(String id) {
        List<ProjectController.Dto> projects = client.get()
                .uri(uri -> uri.path("/rest/v1/projects")
                        .queryParam("id", "eq." + id)
                        .build())
                .retrieve()
                .body(new ParameterizedTypeReference<List<ProjectController.Dto>>() {});

        return projects.stream()
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Record not found"));
    }
    ProjectController.Dto update(String id, ProjectController.Dto project) {
        Map<String, Object> changes = new HashMap<>();
        changes.put("name", project.name().trim());
        changes.put("description", project.description().trim());
        changes.put("client", project.client().trim());
        changes.put("totalMinutes", project.totalMinutes());
        changes.put("iconIndex", project.iconIndex());

        if (Boolean.TRUE.equals(project.isCompleted())) {
            changes.put("isCompleted", true);
        }

        List<ProjectController.Dto> updated = client.patch()
                .uri(uri -> uri.path("/rest/v1/projects")
                        .queryParam("id", "eq." + id)
                        .queryParam("archived", "eq.false")
                        .build())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Prefer", "return=representation")
                .body(changes)
                .retrieve()
                .body(new ParameterizedTypeReference<List<ProjectController.Dto>>() {});

        if (updated.isEmpty()) {
            get(id); // Devuelve 404 si el proyecto no existe.
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Record is archived");
        }

        return updated.get(0);
    }
    void archive(String id) {
        List<ProjectController.Dto> archived = client.patch()
                .uri(uri -> uri.path("/rest/v1/projects")
                        .queryParam("id", "eq." + id)
                        .build())
                .contentType(MediaType.APPLICATION_JSON)
                .header("Prefer", "return=representation")
                .body(Map.of("archived", true))
                .retrieve()
                .body(new ParameterizedTypeReference<List<ProjectController.Dto>>() {});

        if (archived.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Record not found");
        }
    }
}