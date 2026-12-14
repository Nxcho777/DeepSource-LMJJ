package cl.duoc.deepsource.data.firebase

internal enum class PushNotice(val wireValue: String, val message: String) {
    ASSIGNMENT("assignment", "Tus asignaciones se actualizaron."),
    CATALOG("catalog", "Hay cambios en tus proyectos o tareas.");

    companion object {
        fun authorized(event: String?, receivedBinding: String?, activeBinding: String?): PushNotice? {
            if (activeBinding.isNullOrEmpty() || receivedBinding != activeBinding) return null
            return entries.firstOrNull { it.wireValue == event }
        }
    }
}
