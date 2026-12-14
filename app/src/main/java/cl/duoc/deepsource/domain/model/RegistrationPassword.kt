package cl.duoc.deepsource.domain.model

private const val FIREBASE_PASSWORD_SYMBOLS = "^\$*.[]{}()?\"!@#%&/\\,><':;|_~`-"

internal fun registrationPasswordError(password: String): String? {
    val missing = buildList {
        if (password.length < 12) add("al menos 12 caracteres")
        if (password.none { it in 'A'..'Z' }) add("una mayúscula (A–Z)")
        if (password.none { it in 'a'..'z' }) add("una minúscula (a–z)")
        if (password.none { it in '0'..'9' }) add("un número (0–9)")
        if (password.none { it in FIREBASE_PASSWORD_SYMBOLS }) add("un carácter especial como !, @ o #")
    }
    return when {
        password.length > 4096 -> "Usa como máximo 4096 caracteres."
        missing.isNotEmpty() -> "La contraseña requiere ${missing.joinToString()}."
        else -> null
    }
}
