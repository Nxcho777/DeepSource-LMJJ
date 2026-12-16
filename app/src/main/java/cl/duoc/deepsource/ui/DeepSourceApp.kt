package cl.duoc.deepsource.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.ViewModelProvider
import cl.duoc.deepsource.data.auth.AuthRepository
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.UserRole
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.saveable.rememberSaveable
import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.data.firebase.FirebasePlatform
import cl.duoc.deepsource.navigation.AppDestination
import cl.duoc.deepsource.navigation.DeepSourceAuthenticatedContent
import cl.duoc.deepsource.ui.components.DeepSourceAnimatedBackground
import cl.duoc.deepsource.ui.component.DialogBackdropHost
import cl.duoc.deepsource.ui.screen.LoginScreen
import cl.duoc.deepsource.ui.screen.SplashScreen
import cl.duoc.deepsource.ui.viewmodel.LoginViewModel
import cl.duoc.deepsource.ui.viewmodel.AdminManagementViewModel
import cl.duoc.deepsource.ui.viewmodel.WorkspaceViewModel
import cl.duoc.deepsource.widget.DeepSourceWidgetProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.lifecycle.repeatOnLifecycle
import cl.duoc.deepsource.data.remote.validatedNetwork
import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop

data class WidgetNavigationRequest(val sequence: Long, val projectId: String?, val destination: String = "register_time")

@Composable
fun DeepSourceApp(
    startDestination: String = AppDestination.Splash.route,
    widgetRequest: WidgetNavigationRequest? = null
) {
    val context = LocalContext.current.applicationContext
    val auth = remember(context) { FirebaseAuthRepository.get(context) }
    DeepSourceContent(auth, startDestination, widgetRequest,
        workspaceFactory = { user -> WorkspaceViewModel.factory(context, user, auth) },
        refreshWidget = { DeepSourceWidgetProvider.requestRefresh(context) })
}

@Composable
internal fun DeepSourceContent(
    auth: AuthRepository,
    startDestination: String,
    widgetRequest: WidgetNavigationRequest?,
    workspaceFactory: (User) -> ViewModelProvider.Factory,
    refreshWidget: () -> Unit = {},
    observeNetwork: (Context) -> Flow<Boolean> = ::validatedNetwork
) {
    val context = LocalContext.current.applicationContext
    val session by auth.session.collectAsStateWithLifecycle()
    val login: LoginViewModel = viewModel(factory = LoginViewModel.factory(auth))
    val workspaces: AccountWorkspaceStore = viewModel()
    var splash by rememberSaveable { mutableStateOf(startDestination == AppDestination.Splash.route) }
    var loggingOut by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    DisposableEffect(lifecycle, auth) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) scope.launchAuthRefresh(auth)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(session) {
        if (session !is Session.Verified) workspaces.clear()
        if (session != Session.Loading) {
            val owner = (session as? Session.Verified)?.user?.id
            cl.duoc.deepsource.notification.AndroidTimeEntryNotifier.clearForOtherAccounts(context, owner)
        }
        refreshWidget()
    }

    val verified = session as? Session.Verified
    DialogBackdropHost(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (loggingOut) {
            Text("Cerrando sesión…", color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.align(Alignment.Center))
        } else if (splash || session == Session.Loading) {
            SplashScreen(onSplashFinished = { splash = false })
        } else if (verified == null) {
            LoginScreen(login)
        } else {
            val user = verified.user
            key(user.id, user.role) {
                val owner = workspaces.forAccount(user.id, user.role.name)
                val workspace: WorkspaceViewModel = viewModel(viewModelStoreOwner = owner,
                    factory = workspaceFactory(user))
                val administration: AdminManagementViewModel? = if (user.role == UserRole.ADMIN) {
                    viewModel(viewModelStoreOwner = owner, factory = AdminManagementViewModel.factory(auth, user.id))
                } else null
                LaunchedEffect(user) { workspace.updateAccount(user) }
                LaunchedEffect(lifecycle, workspace, observeNetwork) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        launch {
                            observeNetwork(context).drop(1).collect { workspace.refreshCatalog() }
                        }
                        while (true) {
                            workspace.refreshCatalog()
                            FirebasePlatform.refreshSubscription(auth, user.id)
                            delay(FirebasePlatform.refreshIntervalMillis())
                        }
                    }
                }
                DeepSourceAnimatedBackground(Modifier.fillMaxSize())
                DeepSourceAuthenticatedContent(
                    workspaceViewModel = workspace,
                    initialTab = startDestination.takeIf {
                        it == AppDestination.RegisterTime.route || it == AppDestination.Profile.route
                    } ?: AppDestination.Projects.route,
                    widgetRequest = widgetRequest,
                    administration = administration,
                    onLogout = {
                        loggingOut = true
                        workspaces.clear()
                        scope.launch {
                            try {
                                FirebasePlatform.clearSubscription(auth)
                            } finally {
                                if ((auth.session.value as? Session.Verified)?.user?.id == user.id) login.signOut()
                                loggingOut = false
                            }
                        }
                    }
                )
            }
        }
    }
}

internal class AccountWorkspaceStore : ViewModel() {
    private var account: Pair<String, String>? = null
    private var owner: ViewModelStoreOwner? = null

    fun forAccount(uid: String, role: String): ViewModelStoreOwner {
        val key = uid to role
        if (account != key) clear()
        account = key
        return owner ?: object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }.also { owner = it }
    }

    fun clear() {
        owner?.viewModelStore?.clear()
        owner = null
        account = null
    }

    override fun onCleared() = clear()
}

private fun kotlinx.coroutines.CoroutineScope.launchAuthRefresh(auth: AuthRepository) = launch {
    try {
        auth.refresh()
    } catch (error: kotlinx.coroutines.CancellationException) {
        throw error
    } catch (_: Exception) {
        // The visible session or login screen handles the current connectivity state.
    }
}
