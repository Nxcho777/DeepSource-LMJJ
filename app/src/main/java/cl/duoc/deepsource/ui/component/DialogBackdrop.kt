package cl.duoc.deepsource.ui.component

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider

internal const val DialogGlassOpacity = 0.92f
private val LocalDialogBackdrop = staticCompositionLocalOf<DialogBackdrop?> { null }

@Composable
internal fun DialogBackdropHost(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val host = LocalView.current
    val radius = with(LocalDensity.current) { 8.dp.toPx() }
    val backdrop = remember(host, radius) { DialogBackdrop(host, radius) }
    CompositionLocalProvider(LocalDialogBackdrop provides backdrop) {
        Box(modifier, content = content)
    }
}

@Composable
internal fun ApplyDialogBackdrop() {
    val view = LocalView.current
    val window = (view.parent as DialogWindowProvider).window
    val backdrop = LocalDialogBackdrop.current
    DisposableEffect(view, window, backdrop) {
        if (backdrop == null) window.dimBehind(true)
        else backdrop.open(window, view)
        onDispose { backdrop?.close(window) }
    }
}

@Composable
internal fun DeepSourceAlertDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable (() -> Unit)? = null,
    containerColor: Color = AlertDialogDefaults.containerColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = title,
        text = { Box(Modifier.verticalScroll(rememberScrollState())) { text() } },
        confirmButton = {
            ApplyDialogBackdrop()
            confirmButton()
        },
        dismissButton = dismissButton,
        containerColor = containerColor,
        titleContentColor = titleContentColor,
        textContentColor = textContentColor
    )
}

private class DialogBackdrop(private val host: View, radius: Float) {
    private val windows = linkedMapOf<Window, View>()
    private val blur by lazy(LazyThreadSafetyMode.NONE) {
        if (Build.VERSION.SDK_INT >= 31) DialogBlur(radius) else null
    }

    fun open(window: Window, view: View) {
        windows[window] = view
        update()
    }

    fun close(window: Window) {
        val view = windows.remove(window) ?: return
        if (Build.VERSION.SDK_INT >= 31) blur?.applyTo(view, false)
        update()
    }

    private fun update() {
        val active = windows.keys.lastOrNull()
        if (Build.VERSION.SDK_INT >= 31) blur?.applyTo(host, active != null, isHost = true)
        for ((window, view) in windows) {
            val isActive = window == active
            window.dimBehind(isActive, blurred = blur != null)
            if (Build.VERSION.SDK_INT >= 31) blur?.applyTo(view, !isActive)
        }
    }
}

private fun Window.dimBehind(active: Boolean, blurred: Boolean = false) {
    if (active) {
        setDimAmount(if (blurred) 0.42f else 0.60f)
        addFlags(FLAG_DIM_BEHIND)
    } else {
        clearFlags(FLAG_DIM_BEHIND)
    }
}

@RequiresApi(31)
private class DialogBlur(radius: Float) {
    private val hostEffect = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
    private val dialogEffect = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.DECAL)

    fun applyTo(view: View, blurred: Boolean, isHost: Boolean = false) {
        view.setRenderEffect(if (blurred) { if (isHost) hostEffect else dialogEffect } else null)
    }
}
