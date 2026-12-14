package cl.duoc.deepsource.security;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

public record Actor(String uid, Role role, String email, String name) {
    public Actor(String uid, Role role) { this(uid, role, "", ""); }
    public static Actor current() {
        return (Actor) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }

    public boolean admin() { return role == Role.ADMIN; }

    public void requireAdmin() {
        if (!admin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient permissions");
    }

    public void requireCatalogEditor() {
        if (!admin() && role != Role.PROJECT_MANAGER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Insufficient permissions");
        }
    }
}
