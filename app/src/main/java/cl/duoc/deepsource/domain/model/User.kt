package cl.duoc.deepsource.domain.model

enum class UserRole(val label: String) {
    ADMIN("Administrador"),
    PROJECT_MANAGER("Jefe de proyecto"),
    COLLABORATOR("Colaborador"),
    SUPERVISOR("Supervisor");

    val canManageTasks: Boolean get() = this == ADMIN || this == PROJECT_MANAGER
    val canRegisterTime: Boolean get() = this != SUPERVISOR
}

data class User(
    val id: String,
    val name: String,
    val email: String,
    val role: UserRole = UserRole.COLLABORATOR
)
