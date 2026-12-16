package cl.duoc.deepsource.ui.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cl.duoc.deepsource.data.remote.AdminAccount
import cl.duoc.deepsource.domain.model.UserRole
import cl.duoc.deepsource.ui.component.ActionGlyph
import cl.duoc.deepsource.ui.component.DeepSourceAlertDialog
import cl.duoc.deepsource.ui.component.DialogPrimaryButton
import cl.duoc.deepsource.ui.component.DialogTextButton
import cl.duoc.deepsource.ui.component.OutlineAction
import cl.duoc.deepsource.ui.component.OutlineActionButton
import cl.duoc.deepsource.ui.component.ResizingDialog
import cl.duoc.deepsource.ui.theme.DeepSourceColor_26FFFFFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF142338
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF42C7B8
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFAEB9D0
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFF7FAFF
import cl.duoc.deepsource.ui.theme.DeepSourceRedAccent04
import cl.duoc.deepsource.ui.viewmodel.AdminChange
import cl.duoc.deepsource.ui.viewmodel.AdminManagementViewModel
import cl.duoc.deepsource.ui.viewmodel.AdminState

@Composable
internal fun AdminManagementDialog(
    viewModel: AdminManagementViewModel
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    DisposableEffect(viewModel) {
        onDispose { viewModel.close() }
    }

    if (!state.open || !viewModel.canAccess()) return

    val selected = state.selected
    var query by remember { mutableStateOf(state.query) }

    ResizingDialog(
        onDismissRequest = {
            if (!state.busy) viewModel.close()
        },
        wide = true,
        properties = DialogProperties(
            dismissOnClickOutside = false
        )
    ) {
        val focus = LocalFocusManager.current

        val search: () -> Unit = {
            if (!state.busy) {
                focus.clearFocus()
                viewModel.search(query)
            }
        }

        Surface(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .widthIn(max = 540.dp)
                .fillMaxWidth()
                .fillMaxHeight(0.90f),
            shape = RoundedCornerShape(24.dp),
            color = DeepSourceColor_FF142338,
            border = BorderStroke(
                1.dp,
                DeepSourceColor_26FFFFFF
            )
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (selected == null) {
                            "Administrar usuarios"
                        } else {
                            "Usuario"
                        },
                        modifier = Modifier.weight(1f),
                        color = DeepSourceColor_FFF7FAFF,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    DialogTextButton(
                        text = "Cerrar",
                        enabled = !state.busy,
                        onClick = viewModel::close,
                        textColor = DeepSourceColor_FFAEB9D0
                    )
                }

                if (selected == null) {
                    Text(
                        text = "Directorio de usuarios",
                        color = DeepSourceColor_FFAEB9D0,
                        fontSize = 13.sp
                    )

                    OutlinedTextField(
                        value = query,
                        onValueChange = {
                            query = it.take(254)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = {
                            Text("Nombre, correo o UID")
                        },
                        singleLine = true,
                        enabled = !state.busy,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Search
                        ),
                        keyboardActions = KeyboardActions(
                            onSearch = { search() }
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = DeepSourceColor_FF42C7B8,
                            unfocusedBorderColor = DeepSourceColor_26FFFFFF,
                            focusedTextColor = DeepSourceColor_FFF7FAFF,
                            unfocusedTextColor = DeepSourceColor_FFF7FAFF,
                            focusedLabelColor = DeepSourceColor_FF42C7B8,
                            unfocusedLabelColor = DeepSourceColor_FFAEB9D0
                        )
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${state.accounts.size} usuarios cargados",
                            modifier = Modifier.weight(1f),
                            color = DeepSourceColor_FFAEB9D0,
                            fontSize = 12.sp
                        )

                        DialogPrimaryButton(
                            text = "Buscar",
                            onClick = search,
                            enabled = !state.busy,
                            shape = RoundedCornerShape(12.dp),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                } else {
                    OutlineActionButton(
                        text = "Volver a usuarios",
                        onClick = viewModel::backToAccounts,
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                state.error?.let {
                    Text(
                        text = it,
                        color = DeepSourceRedAccent04,
                        fontSize = 13.sp
                    )
                }

                state.message?.let {
                    Text(
                        text = it,
                        color = DeepSourceColor_FF42C7B8,
                        fontSize = 13.sp
                    )
                }

                if (state.busy) {
                    Text(
                        text = "Cargando…",
                        color = DeepSourceColor_FFAEB9D0,
                        fontSize = 13.sp
                    )
                }

                HorizontalDivider(
                    color = DeepSourceColor_26FFFFFF
                )

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("admin-list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    if (selected == null) {
                        accountRows(state, viewModel)
                    } else {
                        accountDetails(selected, state, viewModel)
                    }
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
                    description =
                        "${selected.label} pasará a tener el rol ${change.role.label}."
                }

                is AdminChange.Assignment -> {
                    title = if (change.assigned) {
                        "Confirmar asignación"
                    } else {
                        "Confirmar desasignación"
                    }

                    val action = if (change.assigned) {
                        "asignar"
                    } else {
                        "desasignar"
                    }

                    description =
                        "¿Quieres $action a ${selected.label} en ${change.project.name}?"
                }
            }

            DeepSourceAlertDialog(
                onDismissRequest = viewModel::cancelConfirmation,
                title = { Text(title) },
                text = { Text(description) },
                confirmButton = {
                    DialogPrimaryButton(
                        text = "Confirmar",
                        onClick = viewModel::confirm,
                        shape = RoundedCornerShape(12.dp)
                    )
                },
                dismissButton = {
                    DialogTextButton(
                        text = "Cancelar",
                        onClick = viewModel::cancelConfirmation,
                        textColor = DeepSourceColor_FFAEB9D0
                    )
                },
                containerColor = DeepSourceColor_FF142338,
                titleContentColor = DeepSourceColor_FFF7FAFF,
                textContentColor = DeepSourceColor_FFAEB9D0
            )
        }
    }
}

private fun LazyListScope.accountRows(
    state: AdminState,
    viewModel: AdminManagementViewModel
) {
    if (!state.busy &&
        state.error == null &&
        state.accounts.isEmpty()
    ) {
        item {
            Text(
                text = if (state.next == null) {
                    "No se encontraron usuarios."
                } else {
                    "Sin coincidencias en esta página."
                },
                modifier = Modifier.padding(vertical = 16.dp),
                color = DeepSourceColor_FFAEB9D0,
                fontSize = 13.sp
            )
        }
    }

    items(
        items = state.accounts,
        key = { it.uid }
    ) { account ->
        AdminCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !state.busy) {
                        viewModel.select(account.uid)
                    }
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AccountAvatar(account)

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AccountIdentity(account)
                }

                Text(
                    text = "›",
                    fontSize = 25.sp,
                    color = DeepSourceColor_FFAEB9D0
                )
            }
        }
    }

    if (state.next != null) {
        item {
            OutlineActionButton(
                text = if (state.query.isBlank()) {
                    "Cargar más usuarios"
                } else {
                    "Seguir buscando"
                },
                enabled = !state.busy,
                onClick = viewModel::nextPage,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun LazyListScope.accountDetails(
    account: AdminAccount,
    state: AdminState,
    viewModel: AdminManagementViewModel
) {
    item {
        AdminCard {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AccountAvatar(account)

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AccountIdentity(account)
                    }
                }

                if (account.label != account.uid) {
                    HorizontalDivider(
                        color = DeepSourceColor_26FFFFFF
                    )

                    Text(
                        text = "UID",
                        color = DeepSourceColor_FFAEB9D0,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )

                    Text(
                        text = account.uid,
                        color = DeepSourceColor_FFF7FAFF,
                        fontSize = 12.sp
                    )
                }

                OutlineActionButton(
                    text = "Actualizar datos",
                    onClick = viewModel::refreshDetails,
                    enabled = !state.busy,
                    glyph = ActionGlyph.Refresh,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (!state.detailsLoaded) return

    item {
        SectionTitle("Cambiar rol")
    }

    if (viewModel.isOwnAccount(account.uid)) {
        item {
            AdminCard {
                Text(
                    text = "Tu rol actual se administra desde otra cuenta administradora.",
                    modifier = Modifier.padding(12.dp),
                    color = DeepSourceColor_FFAEB9D0,
                    fontSize = 13.sp
                )
            }
        }
    } else {
        items(UserRole.entries.filter { it != account.role }) { role ->
            OutlineActionButton(
                text = role.label,
                enabled = !state.busy,
                action = OutlineAction.Edit,
                onClick = { viewModel.proposeRole(role) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    item {
        SectionTitle("Asignaciones a proyectos")
    }

    val projects = state.projects
        .filter { !it.archived || it.id in state.assigned }
        .sortedBy { it.name }

    if (projects.isEmpty()) {
        item {
            Text(
                text = "No hay proyectos disponibles.",
                color = DeepSourceColor_FFAEB9D0,
                fontSize = 13.sp
            )
        }
    }

    items(
        items = projects,
        key = { it.id }
    ) { project ->
        val assigned = project.id in state.assigned

        AdminCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin-project-${project.id}")
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = project.name,
                        color = DeepSourceColor_FFF7FAFF,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp
                    )

                    Text(
                        text = when {
                            project.archived -> "Archivado · Asignado"
                            assigned -> "Asignado"
                            else -> "Sin asignar"
                        },
                        color = if (assigned) {
                            DeepSourceColor_FF42C7B8
                        } else {
                            DeepSourceColor_FFAEB9D0
                        },
                        fontSize = 12.sp
                    )
                }

                OutlineActionButton(
                    text = if (assigned) "Desasignar" else "Asignar",
                    enabled = !state.busy &&
                        (assigned || !account.disabled),
                    action = if (assigned) {
                        OutlineAction.Delete
                    } else {
                        OutlineAction.Edit
                    },
                    onClick = {
                        viewModel.proposeAssignment(project.id)
                    }
                )
            }
        }
    }
}

@Composable
private fun AdminCard(
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = DeepSourceColor_FFF7FAFF.copy(alpha = 0.045f),
        border = BorderStroke(
            1.dp,
            DeepSourceColor_26FFFFFF
        ),
        content = content
    )
}

@Composable
private fun AccountAvatar(account: AdminAccount) {
    val initials = account.label
        .trim()
        .split(Regex("\\s+"))
        .filter { it.isNotBlank() }
        .take(2)
        .mapNotNull { it.firstOrNull() }
        .joinToString("")
        .uppercase()
        .ifBlank { "?" }

    Surface(
        modifier = Modifier.size(42.dp),
        shape = CircleShape,
        color = DeepSourceColor_FF42C7B8.copy(alpha = 0.15f),
        border = BorderStroke(
            1.dp,
            DeepSourceColor_FF42C7B8.copy(alpha = 0.20f)
        )
    ) {
        Box(
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initials,
                color = DeepSourceColor_FF42C7B8,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun AccountIdentity(account: AdminAccount) {
    Text(
        text = account.label,
        color = DeepSourceColor_FFF7FAFF,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp
    )

    if (
        account.email.isNotBlank() &&
        account.email != account.label
    ) {
        Text(
            text = account.email,
            color = DeepSourceColor_FFAEB9D0,
            fontSize = 12.sp
        )
    }

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = DeepSourceColor_FF42C7B8.copy(alpha = 0.10f)
    ) {
        Text(
            text = account.role?.label ?: "Rol no reconocido",
            modifier = Modifier.padding(
                horizontal = 8.dp,
                vertical = 4.dp
            ),
            color = DeepSourceColor_FF42C7B8,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
    }

    when {
        account.disabled -> {
            Text(
                text = "Cuenta deshabilitada",
                color = DeepSourceRedAccent04,
                fontSize = 12.sp
            )
        }

        !account.emailVerified -> {
            Text(
                text = "Correo sin verificar",
                color = DeepSourceColor_FFAEB9D0,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun SectionTitle(label: String) {
    Text(
        text = label,
        modifier = Modifier.padding(
            top = 8.dp,
            bottom = 2.dp
        ),
        color = DeepSourceColor_FFF7FAFF,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold
    )
}