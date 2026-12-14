package cl.duoc.deepsource.domain.model

data class CatalogFieldErrors(
    val name: String?,
    val client: String?,
    val description: String?,
    val hours: String?,
    val icon: String? = null
) {
    val valid get() = name == null && client == null && description == null && hours == null && icon == null
}

fun validateCatalogFields(name: String, client: String?, description: String, hours: Int?, icon: Int? = null): CatalogFieldErrors =
    CatalogFieldErrors(
        name = if (name.trim().length in 1..255) null else "Ingresa un nombre de entre 1 y 255 caracteres.",
        client = if (client != null && client.trim().length !in 1..255) "Ingresa un cliente de entre 1 y 255 caracteres." else null,
        description = when {
            client != null && description.isBlank() -> "Ingresa una descripción."
            description.length > 4000 -> "Usa hasta 4000 caracteres."
            else -> null
        },
        hours = if (hours != null && hours in 1..100000) null else "Ingresa entre 1 y 100000 horas.",
        icon = if (icon == null || icon in 0..15) null else "Selecciona un ícono válido."
    )
