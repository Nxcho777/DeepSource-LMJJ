package cl.duoc.deepsource.ui.component

import android.view.WindowManager.LayoutParams
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

@Composable
internal fun ResizingDialog(
    onDismissRequest: () -> Unit,
    wide: Boolean = false,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit
) {
    Dialog(onDismissRequest, properties) {
        ApplyDialogBackdrop()
        val window = (LocalView.current.parent as DialogWindowProvider).window
        SideEffect {
            // En Compose 1.7, desactivar usePlatformDefaultWidth descarta el alto medido por la ventana.
            if (wide && window.attributes.width != LayoutParams.MATCH_PARENT) {
                window.setLayout(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            }
            @Suppress("DEPRECATION")
            window.setSoftInputMode(LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        Box(
            modifier = if (wide) Modifier.fillMaxWidth() else Modifier,
            contentAlignment = Alignment.Center
        ) { content() }
    }
}
