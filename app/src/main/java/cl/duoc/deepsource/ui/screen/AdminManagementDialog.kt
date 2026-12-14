package cl.duoc.deepsource.ui.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cl.duoc.deepsource.data.remote.AdminAccount
import cl.duoc.deepsource.domain.model.UserRole
import cl.duoc.deepsource.ui.theme.DeepSourceColor_26FFFFFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF142338
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF42C7B8
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFAEB9D0
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFE43939
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFF7FAFF
import cl.duoc.deepsource.ui.viewmodel.AdminChange
import cl.duoc.deepsource.ui.viewmodel.AdminManagementViewModel
import cl.duoc.deepsource.ui.viewmodel.AdminState

@Composable
internal fun AdminManagementDialog(viewModel: AdminManagementViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    DisposableEffect(viewModel) { onDispose { viewModel.close() } }
    if (!state.open || !viewModel.canAccess()) return

    val selected = state.selected
    var query by remember { mutableStateOf(state.query) }
    Dialog(
        onDismissRequest = { if (!state.busy) viewModel.close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
    ) {
        val focus = LocalFocusManager.current
        Surface(
            modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 540.dp).fillMaxWidth()
                .fillMaxHeight(0.90f).imePadding(),
            shape = RoundedCornerShape(24.dp), color = DeepSourceColor_FF142338,
            border = BorderStroke(1.dp, DeepSourceColor_26FFFFFF)
        ) {
            Column(Modifier.padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (selected == null) "Administrar usuarios" else "Usuario",
                        modifier = Modifier.weight(1f), color = DeepSourceColor_FFF7FAFF,
                        fontSize = 19.sp, fontWeight = FontWeight.SemiBold
                    )
                    AdminLink("Cerrar", enabled = !state.busy, onClick = viewModel::close)
                }
                if (selected == null) {
                    OutlinedTextField(query, { query = it.take(254) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Nombre, correo o UID") }, singleLine = true, enabled = !state.busy,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DeepSourceColor_FF42C7B8,
                            unfocusedBorderColor = DeepSourceColor_26FFFFFF,
                            focusedTextColor = DeepSourceColor_FFF7FAFF,
                            unfocusedTextColor = DeepSourceColor_FFF7FAFF,
                            unfocusedLabelColor = DeepSourceColor_FFAEB9D0
                        ))
                    Button(
                        onClick = { focus.clearFocus(); viewModel.search(query) }, enabled = !state.busy,
                        modifier = Modifier.align(Alignment.End).padding(vertical = 6.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = DeepSourceColor_FF42C7B8)
                    ) { Text("Buscar") }
                } else {
                    AdminLink("Volver a usuarios", enabled = !state.busy, onClick = viewModel::backToAccounts)
                }
                state.error?.let { Text(it, color = DeepSourceColor_FFE43939, fontSize = 13.sp) }
                state.message?.let { Text(it, color = DeepSourceColor_FF42C7B8, fontSize = 13.sp) }
                if (state.busy) Text("Cargando…", color = DeepSourceColor_FFAEB9D0, fontSize = 13.sp)
                LazyColumn(Modifier.weight(1f).testTag("admin-list"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (selected == null) accountRows(state, viewModel)
                    else accountDetails(selected, state, viewModel)
                }
            }
        }
    }

    if (selected != null) {
        state.pending?.let { change ->
            val title: String
            val description: String
            when (change) {
                is AdminChange.Role -> {
                    title = "Confirmar cambio de rol"
                    description = "${selected.label} pasará a tener el rol ${change.role.label}."
                }
                is AdminChange.Assignment -> {
                    title = if (change.assigned) "Confirmar asignación" else "Confirmar desasignación"
                    val action = if (change.assigned) "asignar" else "desasignar"
                    description = "¿Quieres $action a ${selected.label} en ${change.project.name}?"
                }
            }
            AlertDialog(onDismissRequest = viewModel::cancelConfirmation,
                title = { Text(title) }, text = { Text(description) },
                confirmButton = { AdminLink("Confirmar", onClick = viewModel::confirm) },
                dismissButton = { AdminLink("Cancelar", onClick = viewModel::cancelConfirmation) },
                containerColor = DeepSourceColor_FF142338, titleContentColor = DeepSourceColor_FFF7FAFF,
                textContentColor = DeepSourceColor_FFAEB9D0)
        }
    }
}

private fun LazyListScope.accountRows(state: AdminState, viewModel: AdminManagementViewModel) {
    if (!state.busy && state.error == null && state.accounts.isEmpty()) {
        item {
            Text(if (state.next == null) "No se encontraron usuarios." else "Sin coincidencias en esta página.",
                color = DeepSourceColor_FFAEB9D0, fontSize = 13.sp)
        }
    }
    items(state.accounts, key = { it.uid }) { account ->
        Column(Modifier.fillMaxWidth().clickable(enabled = !state.busy) { viewModel.select(account.uid) }
            .padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            AccountIdentity(account)
        }
        HorizontalDivider(color = DeepSourceColor_26FFFFFF)
    }
    if (state.next != null) {
        item {
            AdminLink(if (state.query.isBlank()) "Cargar más usuarios" else "Seguir buscando",
                enabled = !state.busy, onClick = viewModel::nextPage)
        }
    }
}

private fun LazyListScope.accountDetails(account: AdminAccount, state: AdminState, viewModel: AdminManagementViewModel) {
    item {
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            AccountIdentity(account)
            if (account.label != account.uid) Text(account.uid, color = DeepSourceColor_FFAEB9D0, fontSize = 12.sp)
            AdminLink("Actualizar datos", enabled = !state.busy, onClick = viewModel::refreshDetails)
        }
    }
    if (!state.detailsLoaded) return
    item { SectionTitle("Cambiar rol") }
    if (viewModel.isOwnAccount(account.uid)) {
        item { Text("Tu rol actual se administra desde otra cuenta administradora.",
            color = DeepSourceColor_FFAEB9D0, fontSize = 13.sp) }
    } else {
        items(UserRole.entries.filter { it != account.role }) { role ->
            AdminLink(role.label, enabled = !state.busy, onClick = { viewModel.proposeRole(role) })
        }
    }
    item { SectionTitle("Asignaciones a proyectos") }
    val projects = state.projects.filter { !it.archived || it.id in state.assigned }
        .sortedBy { it.name }
    if (projects.isEmpty()) {
        item { Text("No hay proyectos disponibles.", color = DeepSourceColor_FFAEB9D0, fontSize = 13.sp) }
    }
    items(projects, key = { it.id }) { project ->
        val assigned = project.id in state.assigned
        Row(Modifier.fillMaxWidth().testTag("admin-project-${project.id}"), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(project.name, color = DeepSourceColor_FFF7FAFF, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                Text(when {
                    project.archived -> "Archivado · Asignado"
                    assigned -> "Asignado"
                    else -> "Sin asignar"
                }, color = DeepSourceColor_FFAEB9D0, fontSize = 12.sp)
            }
            AdminLink(if (assigned) "Desasignar" else "Asignar", enabled = !state.busy && (assigned || !account.disabled)) {
                viewModel.proposeAssignment(project.id)
            }
        }
        HorizontalDivider(color = DeepSourceColor_26FFFFFF)
    }
}

@Composable
private fun AccountIdentity(account: AdminAccount) {
    Text(account.label, color = DeepSourceColor_FFF7FAFF, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    if (account.email.isNotBlank() && account.email != account.label) {
        Text(account.email, color = DeepSourceColor_FFAEB9D0, fontSize = 12.sp)
    }
    val status = when {
        account.disabled -> " · Cuenta deshabilitada"
        !account.emailVerified -> " · Correo sin verificar"
        else -> ""
    }
    Text((account.role?.label ?: "Rol no reconocido") + status, color = DeepSourceColor_FF42C7B8, fontSize = 12.sp)
}

@Composable
private fun SectionTitle(label: String) {
    Text(label, modifier = Modifier.padding(top = 8.dp), color = DeepSourceColor_FFF7FAFF,
        fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun AdminLink(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = DeepSourceColor_FF42C7B8,
            disabledContentColor = Color.White.copy(alpha = 0.38f))) { Text(label) }
}
