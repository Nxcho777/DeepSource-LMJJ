package cl.duoc.deepsource.ui.screen

import cl.duoc.deepsource.ui.component.ActionGlyph

import cl.duoc.deepsource.ui.theme.DeepSourceTransparent
import cl.duoc.deepsource.ui.theme.DeepSourceStatisticsGlassTop
import cl.duoc.deepsource.ui.theme.DeepSourceStatisticsGlassBottom
import cl.duoc.deepsource.ui.theme.DeepSourceWhite

import cl.duoc.deepsource.ui.theme.DeepSourceTealAccentOverlay15
import cl.duoc.deepsource.ui.theme.DeepSourceBlueAccent01
import cl.duoc.deepsource.ui.theme.DeepSourceBlueAccent02
import cl.duoc.deepsource.ui.theme.DeepSourceBlueAccent05
import cl.duoc.deepsource.ui.theme.DeepSourceBlueAccent06
import cl.duoc.deepsource.ui.theme.DeepSourceBlueAccent08
import cl.duoc.deepsource.ui.theme.DeepSourceTealAccent05
import cl.duoc.deepsource.ui.theme.DeepSourceBlueAccent11
import cl.duoc.deepsource.ui.theme.DeepSourceTealAccent14
import cl.duoc.deepsource.ui.theme.DeepSourceTealAccent15
import cl.duoc.deepsource.ui.theme.DeepSourceBlueAccent17
import cl.duoc.deepsource.ui.theme.DeepSourceBlueSurface01
import cl.duoc.deepsource.ui.theme.DeepSourceRedAccent02
import cl.duoc.deepsource.ui.theme.DeepSourceRedAccent06
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFFFC36A
import cl.duoc.deepsource.ui.theme.DeepSourceTeal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cl.duoc.deepsource.ui.component.BalancedActions
import cl.duoc.deepsource.ui.component.DialogGlassOpacity
import cl.duoc.deepsource.ui.component.OutlineAction
import cl.duoc.deepsource.ui.component.OutlineActionButton
import cl.duoc.deepsource.ui.component.ResizingDialog
import cl.duoc.deepsource.ui.theme.DeepSourceDarkSurface06
import cl.duoc.deepsource.ui.component.CatalogFeedback
import cl.duoc.deepsource.ui.component.SkeletonKind
import cl.duoc.deepsource.ui.component.SkeletonRows
import cl.duoc.deepsource.ui.viewmodel.CatalogPhase
import cl.duoc.deepsource.ui.viewmodel.CatalogRequest
import cl.duoc.deepsource.ui.viewmodel.refreshesConfirmedResult
import cl.duoc.deepsource.domain.model.Project
import cl.duoc.deepsource.domain.model.ProjectStatistics
import cl.duoc.deepsource.domain.model.TimeEntry
import cl.duoc.deepsource.domain.model.User
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Ink = DeepSourceBlueAccent01
private val Teal = DeepSourceTeal
private val Soft = DeepSourceBlueSurface01
private val Palette = listOf(
    DeepSourceTealAccent05, DeepSourceBlueAccent17, DeepSourceRedAccent06,
    DeepSourceBlueAccent11, DeepSourceRedAccent02, DeepSourceTealAccent15
)
private val Pending = DeepSourceTealAccent14

private fun minutesLabel(minutes: Int): String =
    minutesLabel(minutes.toLong())

private fun minutesLabel(minutes: Long): String =
    "${minutes / 60} h ${(minutes % 60).toString().padStart(2, '0')} min"

@Composable
internal fun ProjectStatisticsDialog(
    project: Project,
    entries: List<TimeEntry>,
    users: List<User>,
    tasks: List<cl.duoc.deepsource.domain.model.ProjectTask>,
    iconRes: Int,
    onDismiss: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    participantNames: Map<String, String> = emptyMap(),
    historyPhase: CatalogPhase,
    catalogRequest: CatalogRequest,
    catalogError: String?,
    onRetry: () -> Unit,
    tasksContent: @Composable () -> Unit
) {
    val taskNames = remember(tasks) { tasks.associate { it.id to it.name } }
    var tab by remember(project.id) { mutableIntStateOf(0) }
    var selectedEntry by remember(project.id) { mutableStateOf<TimeEntry?>(null) }
    val statistics = remember(project.totalMinutes, project.registeredMinutes, entries) {
        ProjectStatistics.calculate(project.totalMinutes, entries, project.registeredMinutes.toLong())
    }
    val byUser = statistics.byUser
    val displayedPhase = if (tab == 1 && historyPhase == CatalogPhase.CONTENT && byUser.isEmpty()) CatalogPhase.EMPTY else historyPhase
    val showConfirmedEmpty = displayedPhase == CatalogPhase.EMPTY ||
        displayedPhase == CatalogPhase.REFRESHING && catalogRequest.refreshesConfirmedResult
    val totalLogged = statistics.registeredMinutes
    val projectTotal = statistics.plannedMinutes
    val percent = statistics.percent
    val names = remember(users, participantNames) { participantNames + users.associate { it.id to it.name } }

    ResizingDialog(onDismissRequest = onDismiss, wide = true) {
        Column(
            Modifier.fillMaxWidth(.90f).widthIn(max = 540.dp)
                .fillMaxHeight(0.70f)
                .clip(RoundedCornerShape(28.dp))
                .background(DeepSourceDarkSurface06.copy(alpha = DialogGlassOpacity))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(DeepSourceStatisticsGlassTop, DeepSourceStatisticsGlassBottom)
                    )
                )
                .border(1.dp, DeepSourceTealAccentOverlay15, RoundedCornerShape(28.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(iconRes), contentDescription = null, modifier = Modifier.size(48.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(project.name, color = DeepSourceWhite, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Text(project.description.ifBlank { project.client }, color = Soft, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text("✕", color = DeepSourceWhite, fontSize = 23.sp,
                    modifier = Modifier.clickable(role = Role.Button, onClick = onDismiss).minimumInteractiveComponentSize().padding(8.dp))
            }
            if (project.archived) Text("Archivado · Eliminado del catálogo", color = Soft, fontSize = 12.sp)
            // Solo el contenido se desplaza; el encabezado y la X permanecen fijos.
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (onEdit != null || onDelete != null) {
                    BalancedActions {
                        onEdit?.let { OutlineActionButton("Editar proyecto", onClick = it, action = OutlineAction.Edit, glyph = ActionGlyph.Edit) }
                        onDelete?.let { OutlineActionButton("Eliminar proyecto", onClick = it, action = OutlineAction.Delete, glyph = ActionGlyph.Delete) }
                    }
                }
                val participantsLabel = "${byUser.size} participantes con registros"
                Text(
                    if (project.archived) participantsLabel
                    else "${project.status.label}  ·  $participantsLabel",
                    color = Teal,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )

                BoxWithConstraints(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(DeepSourceBlueAccent02.copy(alpha = 0.72f))
                        .padding(10.dp)
                ) {
                    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                    val chartSize = (88.dp * fontScale).coerceAtMost(maxWidth)
                    val horizontal = maxWidth >= chartSize + 17.dp + 140.dp * fontScale

                    val chart: @Composable () -> Unit = {
                        Box(
                            Modifier.size(chartSize),
                            contentAlignment = Alignment.Center
                        ) {
                            Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                                val stroke = 12.dp.toPx()

                                drawArc(
                                    Pending, -90f, 360f, false,
                                    style = Stroke(stroke, cap = StrokeCap.Butt)
                                )

                                var start = -90f
                                var remaining = 360f

                                byUser.forEachIndexed { index, (_, minutes) ->
                                    val degrees = if (projectTotal > 0)
                                        minutes.toFloat() / projectTotal * 360f
                                    else 0f

                                    val arc = degrees
                                        .coerceAtMost(remaining)
                                        .coerceAtLeast(0f)

                                    if (arc > 0f) {
                                        drawArc(
                                            Palette[index % Palette.size],
                                            start, arc, false,
                                            style = Stroke(stroke, cap = StrokeCap.Butt)
                                        )
                                    }

                                    start += arc
                                    remaining -= arc
                                }
                            }

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    "$percent%",
                                    color = DeepSourceWhite,
                                    fontSize = 22.sp,
                                    lineHeight = 26.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center
                                )

                                Text(
                                    "Avance",
                                    color = Soft,
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }

                    val legend: @Composable () -> Unit = {
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "Aporte por participante",
                                color = DeepSourceWhite,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            byUser.take(5).forEachIndexed { index, (id, minutes) ->
                                ContributionLegendRow(
                                    name = names[id] ?: "Usuario desconocido",
                                    value = if (projectTotal > 0)
                                        "${minutes * 100 / projectTotal}%"
                                    else "—",
                                    dotColor = Palette[index % Palette.size]
                                )
                            }

                            ContributionLegendRow(
                                name = "Pendiente",
                                value = "${100 - percent}%",
                                dotColor = Pending
                            )
                        }
                    }

                    if (horizontal) {
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            chart()

                            Box(
                                Modifier.width(1.dp)
                                    .fillMaxHeight()
                                    .background(Soft.copy(alpha = 0.20f))
                            )

                            Column(Modifier.weight(1f)) {
                                legend()
                            }
                        }
                    } else {
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            chart()

                            Box(
                                Modifier.fillMaxWidth()
                                    .height(1.dp)
                                    .background(Soft.copy(alpha = 0.20f))
                            )

                            legend()
                        }
                    }
                }

                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Stat(
                        "${minutesLabel(totalLogged)}",
                        "Registradas",
                        Modifier.weight(1f).fillMaxHeight()
                    )
                    Stat(
                        "${minutesLabel(projectTotal)}",
                        "Asignadas",
                        Modifier.weight(1f).fillMaxHeight()
                    )
                }

                ProjectDetailTabs(tab) { tab = it }
                if (tab <= 1) CatalogFeedback(displayedPhase, catalogRequest, error = catalogError, retry = onRetry)
                when (tab) {
                    0 -> {
                        val ordered = remember(entries) { entries.sortedWith(compareByDescending<TimeEntry> { it.date }.thenByDescending { it.id }) }
                        if (historyPhase == CatalogPhase.INITIAL) SkeletonRows(SkeletonKind.HISTORY)
                        if (ordered.isEmpty() && showConfirmedEmpty) EmptyText("Aún no hay registros de horas para este proyecto.")
                        if (ordered.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ordered.forEach { entry ->
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(DeepSourceBlueAccent05.copy(alpha = 0.72f))
                                     .clickable { selectedEntry = entry }.padding(11.dp)) {
                                    Row {
                                        Text(names[entry.userId] ?: "Usuario desconocido", color = DeepSourceWhite,
                                            fontWeight = FontWeight.SemiBold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                        Text(minutesLabel(entry.durationMinutes), color = Teal, fontSize = 12.sp)
                                    }
                                    Text("${entry.date}  ·  ${entry.taskId?.let { taskNames[it] } ?: "Trabajo general"}",
                                        color = Soft, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    1 -> {
                        if (displayedPhase == CatalogPhase.INITIAL) SkeletonRows(SkeletonKind.PARTICIPANT)
                        if (byUser.isEmpty() && showConfirmedEmpty) EmptyText("Todavía no hay participantes con horas registradas.")
                        if (byUser.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            byUser.forEach { (id, minutes) ->
                                val index = byUser.indexOfFirst { it.first == id }
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(DeepSourceBlueAccent05.copy(alpha = 0.72f)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(12.dp).background(Palette[index % Palette.size], CircleShape))
                                    Spacer(Modifier.width(10.dp))
                                    Text(names[id] ?: "Usuario desconocido", color = DeepSourceWhite,
                                        fontSize = 13.sp, modifier = Modifier.weight(1f))
                                    Text(minutesLabel(minutes), color = Teal, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    2 -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Detail("Cliente", project.client)
                        Detail("Descripción", project.description)
                        Detail("Estado", if (project.archived) "Archivado" else project.status.label)
                        Detail("Tiempo pendiente", minutesLabel(statistics.pendingMinutes))
                        if (statistics.hasOvertime)
                            Text("Se registraron horas por encima del total asignado.", color = DeepSourceColor_FFFFC36A, fontSize = 12.sp)
                    }
                    3 -> tasksContent()
                    else -> Unit
                }
            } // scrollable content
        }
    }
    selectedEntry?.let { entry ->
        ResizingDialog(onDismissRequest = { selectedEntry = null }, wide = true) {
            Column(
                Modifier.fillMaxWidth(.88f).widthIn(max = 480.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(DeepSourceDarkSurface06.copy(alpha = DialogGlassOpacity))
                    .background(
                        Brush.verticalGradient(
                            listOf(DeepSourceStatisticsGlassTop, DeepSourceStatisticsGlassBottom)
                        )
                    )
                    .border(1.dp, Teal.copy(alpha = 0.65f), RoundedCornerShape(24.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Resumen del registro", color = DeepSourceWhite,
                            fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(project.name, color = Soft, fontSize = 12.sp)
                    }
                    Text("✕", color = DeepSourceWhite, fontSize = 22.sp,
                        modifier = Modifier.clickable(role = Role.Button) { selectedEntry = null }.minimumInteractiveComponentSize().padding(6.dp))
                }
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(DeepSourceBlueAccent05.copy(alpha = 0.72f)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Detail("Tarea", entry.taskId?.let { taskNames[it] } ?: "Trabajo general")
                    Detail("Participante", names[entry.userId] ?: "Usuario desconocido")
                    Detail("Fecha", entry.date)
                    Detail("Tiempo registrado", minutesLabel(entry.durationMinutes))
                    Detail("Sincronización", when (entry.syncState) {
                        cl.duoc.deepsource.domain.model.SyncState.LOCAL_ONLY -> "Histórico local"
                        cl.duoc.deepsource.domain.model.SyncState.PENDING -> "Pendiente"
                        cl.duoc.deepsource.domain.model.SyncState.SYNCED -> "Sincronizado"
                        cl.duoc.deepsource.domain.model.SyncState.REJECTED -> "Rechazado"
                    })
                    Detail("Descripción del registro", entry.note.ifBlank { "Sin descripción" })
                }
                Text("Volver al historial", color = Teal, fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                        .clickable { selectedEntry = null }.minimumInteractiveComponentSize().padding(8.dp))
            }
        }
    }
}

@Composable
private fun ProjectDetailTabs(selected: Int, onSelect: (Int) -> Unit) {
    val labels = listOf("Historial", "Participantes", "Detalles", "Tareas")
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current

    val tabStyle = LocalTextStyle.current.copy(
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold
    )

    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(DeepSourceBlueAccent08.copy(alpha = 0.72f))
            .selectableGroup()
            .padding(3.dp)
    ) {
        val minimumWidths = labels.map { label ->
            val textWidth = with(density) {
                textMeasurer.measure(
                    text = label,
                    style = tabStyle,
                    maxLines = 1,
                    softWrap = false
                ).size.width.toDp()
            }

            maxOf(48.dp, textWidth + 13.dp)
        }

        val requiredWidth = minimumWidths.fold(0.dp) { total, width ->
            total + width
        }

        val extraWidth =
            (maxWidth - requiredWidth).coerceAtLeast(0.dp) / labels.size

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            labels.forEachIndexed { index, label ->
                Box(
                    Modifier
                        .width(minimumWidths[index] + extraWidth)
                        .clip(RoundedCornerShape(9.dp))
                        .background(
                            if (selected == index) Teal
                            else DeepSourceTransparent
                        )
                        .selectable(selected == index, role = Role.Tab) {
                            onSelect(index)
                        }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = tabStyle,
                        textAlign = TextAlign.Center,
                        color = if (selected == index) Ink else Soft,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}
@Composable
private fun ContributionLegendRow(
    name: String,
    value: String,
    dotColor: Color
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            Modifier.size(8.dp)
                .background(dotColor, CircleShape)
        )

        Text(
            name,
            color = Soft,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        Text(
            value,
            color = DeepSourceWhite,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun Stat(
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp))
            .background(DeepSourceBlueAccent06.copy(alpha = 0.72f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            value,
            color = DeepSourceWhite,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            lineHeight = 18.sp
        )

        Text(
            label,
            color = Soft,
            fontSize = 11.sp,
            lineHeight = 14.sp
        )
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Column {
        Text(label, color = Teal, fontSize = 12.sp)
        Text(value.ifBlank { "Sin información" }, color = DeepSourceWhite, fontSize = 13.sp)
    }
}

@Composable
private fun EmptyText(message: String) {
    Box(Modifier.fillMaxWidth().padding(22.dp), contentAlignment = Alignment.Center) {
        Text(message, color = Soft, fontSize = 12.sp)
    }
}
