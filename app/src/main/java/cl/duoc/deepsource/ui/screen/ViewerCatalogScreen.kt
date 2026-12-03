package cl.duoc.deepsource.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import cl.duoc.deepsource.data.remote.SupabaseAuthSession
import cl.duoc.deepsource.data.remote.TimeEntriesRemote
import cl.duoc.deepsource.navigation.AppDestination
import cl.duoc.deepsource.navigation.DeepSourceAuthenticatedContent
import cl.duoc.deepsource.ui.viewmodel.WorkspaceViewModel
import kotlinx.coroutines.CancellationException
import cl.duoc.deepsource.data.remote.TimeEntryPermissions

@Composable
fun ViewerCatalogScreen(
    session: SupabaseAuthSession,
    widgetRequest: cl.duoc.deepsource.ui.WidgetNavigationRequest? = null,
    onLogout: () -> Unit
) {
    var permissions by remember(session) {
        mutableStateOf<TimeEntryPermissions?>(null)
    }
    var error by remember(session) { mutableStateOf<String?>(null) }
    var retry by remember(session) { mutableStateOf(0) }
    LaunchedEffect(session, retry) {
        error = null
        try {
            permissions = TimeEntriesRemote.permissions(session.accessToken)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "No se pudieron cargar los permisos de tu cuenta."
        }
    }

    val allowed = permissions
    if (allowed == null) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = error ?: "Cargando tu espacio de trabajo…",
                color = MaterialTheme.colorScheme.onBackground
            )
            if (error != null) {
                TextButton(onClick = { retry++ }) { Text("Reintentar") }
                TextButton(onClick = onLogout) { Text("Cerrar sesión") }
            }
        }
        return
    }

    val context = LocalContext.current
    val owner = remember(session) {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(owner) {
        onDispose { owner.viewModelStore.clear() }
    }

    val workspace: WorkspaceViewModel = viewModel(
        viewModelStoreOwner = owner,
        factory = WorkspaceViewModel.cloudFactory(context, session, canReadTeamHistory = allowed.canReadTeamHistory, canManageProjects = allowed.canManageProjects)
    )

    DeepSourceAuthenticatedContent(
        workspaceViewModel = workspace,
        initialTab = when (widgetRequest?.destination) {
            AppDestination.RegisterTime.route -> if (allowed.canRegisterTime) AppDestination.RegisterTime.route else AppDestination.Projects.route
            AppDestination.Profile.route -> AppDestination.Profile.route
            else -> AppDestination.Projects.route
        },
        widgetRequest = if (allowed.canRegisterTime) widgetRequest else widgetRequest?.takeIf { it.destination != AppDestination.RegisterTime.route },
        onLogout = onLogout,
        canRegisterTime = allowed.canRegisterTime,
        usesSupabase = true
    )
}