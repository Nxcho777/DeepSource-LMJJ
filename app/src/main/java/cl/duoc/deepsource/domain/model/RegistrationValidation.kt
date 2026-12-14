package cl.duoc.deepsource.domain.model

import java.time.LocalDate
import java.time.format.DateTimeParseException

data class RegistrationErrors(
    val date: String? = null,
    val hours: String? = null,
    val minutes: String? = null,
    val duration: String? = null,
    val task: String? = null,
    val description: String? = null
) {
    val valid get() = date == null && hours == null && minutes == null && duration == null &&
        task == null && description == null
}

fun parseRegistrationDate(value: String): LocalDate? = try {
    LocalDate.parse(value)
} catch (_: DateTimeParseException) {
    null
}

fun registrationDuration(hours: String, minutes: String): Int {
    val wholeHours = hours.toIntOrNull()?.takeIf { it in 0..23 } ?: return 0
    val extraMinutes = minutes.toIntOrNull()?.takeIf { it in 0..59 } ?: return 0
    return wholeHours * 60 + extraMinutes
}

fun validateRegistration(
    date: LocalDate?, hours: String, minutes: String, taskId: String?, description: String,
    dates: RegistrationDates = RegistrationDates()
): RegistrationErrors {
    val hoursValid = hours.toIntOrNull()?.let { it in 0..23 } == true
    val minutesValid = minutes.toIntOrNull()?.let { it in 0..59 } == true
    return RegistrationErrors(
        date = when {
            date == null -> "Selecciona una fecha válida."
            !dates.allows(date) -> "Selecciona un día hábil de esta semana o la anterior, hasta hoy."
            else -> null
        },
        hours = if (hoursValid) null else "Selecciona entre 0 y 23 horas.",
        minutes = if (minutesValid) null else "Selecciona entre 0 y 59 minutos.",
        duration = if (hoursValid && minutesValid && registrationDuration(hours, minutes) == 0)
            "Debes ingresar una duración mayor a cero." else null,
        task = if (taskId.isNullOrBlank()) "Selecciona una tarea disponible." else null,
        description = if (description.trim().length > 2000) "Usa hasta 2000 caracteres en la descripción." else null
    )
}

fun profileNameError(name: String): String? =
    if (name.trim().length in 1..100) null else "Ingresa un nombre de entre 1 y 100 caracteres."
