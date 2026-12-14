package cl.duoc.deepsource.security;

public enum Role {
    ADMIN, PROJECT_MANAGER, COLLABORATOR, SUPERVISOR;

    public static Role fromClaim(Object value) {
        if (value == null) return COLLABORATOR;
        if (!(value instanceof String name)) throw new IllegalArgumentException("Invalid role");
        return valueOf(name);
    }
}
