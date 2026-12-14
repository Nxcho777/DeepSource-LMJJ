package cl.duoc.deepsource.ui.viewmodel

import java.io.IOException
import retrofit2.HttpException

private fun accessError(status: Int): String? = when (status) {
    401 -> "La sesión no está vigente. Vuelve a iniciar sesión."
    403 -> "Tu cuenta no tiene permiso para esta operación."
    429 -> "Hay demasiadas solicitudes. Espera un momento y vuelve a intentar."
    else -> null
}

internal fun catalogErrorMessage(error: Exception): String = when (error) {
    is IOException -> "Sin conexión al catálogo. Puedes seguir consultando y registrando horas."
    is HttpException -> accessError(error.code()) ?: when (error.code()) {
        400 -> "Revisa los datos del formulario."
        404 -> "El elemento ya no está disponible. Actualiza el catálogo."
        409 -> "El catálogo cambió. Actualízalo y vuelve a intentar."
        else -> "El catálogo no está disponible. Vuelve a intentar."
    }
    else -> "No se pudo realizar la operación del catálogo."
}

internal fun catalogFailure(error: Exception, accessDenied: Boolean = false): CatalogRequest.Failed =
    CatalogRequest.Failed(
        catalogErrorMessage(error), offline = error is IOException,
        accessDenied = accessDenied || (error as? HttpException)?.code() in setOf(401, 403)
    )

internal fun profileErrorMessage(error: Exception): String = when (error) {
    is IOException -> "Sin conexión. Vuelve a intentar cuando se restablezca."
    is HttpException -> accessError(error.code()) ?: "No se pudo guardar el perfil. Vuelve a intentar."
    else -> "No se pudo guardar el perfil."
}

internal fun registrationErrorMessage(error: Exception): String = when (error) {
    is IllegalArgumentException -> "Revisa la fecha, el proyecto y la tarea antes de volver a guardar."
    else -> "No se pudo guardar el registro en este dispositivo."
}
