package cl.duoc.deepsource.ui.screen

internal fun profileInitials(name: String?): String =
    name?.split(" ")?.filter { it.isNotBlank() }?.take(2)
        ?.joinToString("") { it.first().uppercase() }.orEmpty()
