package cl.duoc.deepsource.data.firebase

internal object RemoteSettings {
    const val KEY = "catalog_refresh_seconds"
    const val DEFAULT_SECONDS = 30L
    fun intervalMillis(value: Long): Long =
        (value.takeIf { it in 30L..300L } ?: DEFAULT_SECONDS) * 1000L
}
