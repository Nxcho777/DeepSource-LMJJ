package cl.duoc.deepsource.ui.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import cl.duoc.deepsource.ui.animation.motionDurationMillis
import cl.duoc.deepsource.ui.theme.DeepSourceBlueAccentOverlay08
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFE43939
import cl.duoc.deepsource.ui.theme.DeepSourceTeal
import cl.duoc.deepsource.ui.theme.DeepSourceTealAccentOverlay06
import cl.duoc.deepsource.ui.theme.DeepSourceVioletAccent01
import cl.duoc.deepsource.ui.theme.DeepSourceWhiteOverlay06
import cl.duoc.deepsource.ui.theme.DeepSourceWhiteOverlay09
import cl.duoc.deepsource.ui.viewmodel.CatalogPhase
import cl.duoc.deepsource.ui.viewmodel.CatalogRequest

internal enum class SkeletonKind(val label: String) {
    PROJECT("Cargando proyectos"),
    TASK("Cargando tareas"),
    HISTORY("Cargando historial de horas"),
    PARTICIPANT("Cargando participantes"),
    SELECTOR("Cargando proyectos para el registro")
}

@Composable
internal fun SkeletonRows(kind: SkeletonKind, modifier: Modifier = Modifier, count: Int = 3) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val duration = motionDurationMillis(1_500)
    val progress = if (duration > 0 && lifecycle.isAtLeast(Lifecycle.State.STARTED)) {
        rememberInfiniteTransition(label = "Carga de catálogo").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(duration, easing = LinearEasing)),
            label = "Brillo de carga"
        )
    } else null
    val shimmering = Modifier.drawWithCache {
        val band = size.width * .55f
        val colors = listOf(DeepSourceWhiteOverlay06, DeepSourceTealAccentOverlay06, DeepSourceWhiteOverlay06)
        onDrawBehind {
            if (progress == null || size.width <= 0f) {
                drawRect(DeepSourceWhiteOverlay06)
            } else {
                val x = (size.width + band * 2) * progress.value - band
                drawRect(Brush.linearGradient(colors, Offset(x - band, 0f), Offset(x + band, size.height)))
            }
        }
    }
    Column(modifier.fillMaxWidth().testTag("skeleton-${kind.name.lowercase()}").semantics {
        contentDescription = kind.label
        progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
    }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(count) {
            val shape = RoundedCornerShape(if (kind == SkeletonKind.PROJECT) 20.dp else 14.dp)
            Column(Modifier.fillMaxWidth().clip(shape).background(DeepSourceBlueAccentOverlay08)
                .border(1.dp, DeepSourceWhiteOverlay09, shape).padding(if (kind == SkeletonKind.PROJECT) 16.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (kind == SkeletonKind.PROJECT || kind == SkeletonKind.SELECTOR || kind == SkeletonKind.PARTICIPANT) {
                        val size = if (kind == SkeletonKind.PARTICIPANT) 12.dp else 48.dp
                        Box(Modifier.size(size).clip(CircleShape).then(shimmering))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Line(shimmering, .68f)
                        if (kind != SkeletonKind.PARTICIPANT) Line(shimmering, .87f, height = 8)
                    }
                    if (kind != SkeletonKind.PROJECT) Box(Modifier.size(38.dp, 9.dp).clip(CircleShape).then(shimmering))
                }
                if (kind == SkeletonKind.PROJECT) {
                    Line(shimmering, .42f)
                    Line(shimmering, 1f, height = 5)
                }
            }
        }
    }
}

@Composable
private fun Line(shimmer: Modifier, width: Float, height: Int = 11) {
    Box(Modifier.fillMaxWidth(width).height(height.dp).clip(CircleShape).then(shimmer))
}

@Composable
internal fun CatalogFeedback(
    phase: CatalogPhase,
    request: CatalogRequest,
    modifier: Modifier = Modifier,
    error: String? = null,
    retry: (() -> Unit)? = null
) {
    val failure = request as? CatalogRequest.Failed
    val message = when (phase) {
        CatalogPhase.REFRESHING -> "Actualizando…"
        CatalogPhase.OFFLINE -> "Sin conexión · Mostrando datos guardados."
        CatalogPhase.ERROR -> error ?: if (failure?.offline == true) "Sin conexión. Vuelve a intentar cuando se restablezca." else failure?.message
        else -> null
    } ?: return
    Column(modifier) {
        Text(message, color = if (phase == CatalogPhase.ERROR) DeepSourceColor_FFE43939 else DeepSourceVioletAccent01, fontSize = 12.sp)
        if (retry != null && (phase == CatalogPhase.ERROR || phase == CatalogPhase.OFFLINE)) {
            TextButton(onClick = retry) { Text("Reintentar", color = DeepSourceTeal) }
        }
    }
}
