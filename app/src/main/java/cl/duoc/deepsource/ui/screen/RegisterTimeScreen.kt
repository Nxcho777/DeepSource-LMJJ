package cl.duoc.deepsource.ui.screen

import cl.duoc.deepsource.ui.theme.DeepSourceColor_08FFFFFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_12FFFFFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_1939BFAF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_1F42C7B8
import cl.duoc.deepsource.ui.theme.DeepSourceColor_26FFFFFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_3039BFAF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_462E73E6
import cl.duoc.deepsource.ui.theme.DeepSourceColor_4A4F33C4
import cl.duoc.deepsource.ui.theme.DeepSourceColor_4D42C7B8
import cl.duoc.deepsource.ui.theme.DeepSourceColor_90142035
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF080D1C
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF0C1529
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF2AAE9E
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF365B61
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF42C7B8
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FF7D8AA7
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFAEB9D0
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFE43939
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFF7FAFF
import cl.duoc.deepsource.ui.theme.DeepSourceColor_FFFF6B6B


import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import cl.duoc.deepsource.ui.component.ProjectIcons
import cl.duoc.deepsource.R
import cl.duoc.deepsource.domain.model.Project
import cl.duoc.deepsource.notification.NotificationPermissionStore
import cl.duoc.deepsource.domain.model.ProjectTask
import cl.duoc.deepsource.domain.model.RegistrationDates
import cl.duoc.deepsource.ui.component.DeepSourceBottomNavigation
import cl.duoc.deepsource.ui.component.DeepSourceTab
import cl.duoc.deepsource.ui.component.TimeReceiptDialog
import cl.duoc.deepsource.ui.viewmodel.WorkspaceViewModel
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneOffset
import java.time.LocalTime
import kotlinx.coroutines.delay
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import androidx.compose.ui.window.DialogProperties
import cl.duoc.deepsource.ui.components.DeepSourceAnimatedBackground
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import cl.duoc.deepsource.ui.viewmodel.WorkspaceUiState

private val RegisterSurface = DeepSourceColor_FF080D1C
private val RegisterText = DeepSourceColor_FFF7FAFF
private val RegisterMuted = DeepSourceColor_FFAEB9D0
private val RegisterSubtle = DeepSourceColor_FF7D8AA7
private val RegisterTeal = DeepSourceColor_FF42C7B8
private val RegisterAction = DeepSourceColor_FF2AAE9E
private val RegisterBorder = DeepSourceColor_26FFFFFF
private val RegisterError = DeepSourceColor_FFFF6B6B

private enum class DurationPickerStep { Hours, Minutes }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RegisterTimeScreen(
    viewModel: WorkspaceViewModel,
    onProjects: () -> Unit,
    onProfile: () -> Unit,
    onCatalog: (() -> Unit)? = null,
    showHistoryTabs: Boolean = onCatalog != null
    ) {

    val context = LocalContext.current
    val permissionStore = remember(context) { NotificationPermissionStore(context) }
    var offerNotificationPermission by remember(permissionStore) { mutableStateOf(permissionStore.shouldOfferRequest()) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val workspace by viewModel.uiState.collectAsStateWithLifecycle()
    val form by viewModel.registerState.collectAsStateWithLifecycle()
    val taskState by viewModel.taskState.collectAsStateWithLifecycle()
    val catalogError by viewModel.catalogError.collectAsStateWithLifecycle()
    val holidays by viewModel.holidayDates.collectAsStateWithLifecycle()
    val date = LocalDate.parse(form.date)
    var datePickerOpen by rememberSaveable { mutableStateOf(false) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var projectPickerOpen by rememberSaveable { mutableStateOf(false) }
    var taskPickerOpen by rememberSaveable { mutableStateOf(false) }
    var createTaskOpen by rememberSaveable { mutableStateOf(false) }
    var taskToEdit by remember { mutableStateOf<ProjectTask?>(null) }
    var taskToDelete by remember { mutableStateOf<ProjectTask?>(null) }
    var newTaskName by rememberSaveable { mutableStateOf("") }
    var newTaskDescription by rememberSaveable { mutableStateOf("") }
    var newTaskHours by rememberSaveable { mutableStateOf("1") }
    LaunchedEffect(taskState.createdProjectId) {
        if (taskState.createdProjectId != null) {
            createTaskOpen = false
            taskToEdit = null
            viewModel.resetTaskState()
        }
    }
    var durationPickerOpen by rememberSaveable { mutableStateOf(false) }
    var durationPickerStep by rememberSaveable { mutableStateOf(DurationPickerStep.Hours) }
    var pendingHours by rememberSaveable { mutableStateOf(0) }
    var pendingMinutes by rememberSaveable { mutableStateOf(0) }
    val project = workspace.selectedProject
    val user = workspace.currentUser
    LaunchedEffect(user?.id) {
        if (user != null && form.userId != user.id) viewModel.selectUser(user.id)
    }
    val openDurationPicker = {
        pendingHours = (form.hours.toIntOrNull() ?: 0).coerceIn(0, 23)
        pendingMinutes = (form.minutes.toIntOrNull() ?: 0).coerceIn(0, 59)
        durationPickerStep = DurationPickerStep.Hours
        durationPickerOpen = true
    }

    // Ventanas de tareas: superficies oscuras y tipografía de alto contraste.
    val taskDialogShape = RoundedCornerShape(22.dp)
    val taskFieldColors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
        focusedTextColor = RegisterText,
        unfocusedTextColor = RegisterText,
        focusedLabelColor = RegisterTeal,
        unfocusedLabelColor = RegisterMuted,
        focusedBorderColor = RegisterTeal,
        unfocusedBorderColor = RegisterBorder,
        cursorColor = RegisterTeal,
        focusedContainerColor = DeepSourceColor_90142035,
        unfocusedContainerColor = DeepSourceColor_90142035
    )
    if (taskPickerOpen && project != null) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { taskPickerOpen = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(taskDialogShape)
                    .background(RegisterSurface.copy(alpha = 0.52f))
                    .border(1.dp, RegisterBorder, taskDialogShape)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Tareas de ${project.name}", color = RegisterText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text("Selecciona una actividad para registrar tu tiempo.", color = RegisterMuted, fontSize = 12.sp)
                Column(
                    modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    workspace.tasks.filter { it.projectId == project.id && !it.archived }.forEach { task ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(DeepSourceColor_90142035.copy(alpha = 0.70f))
                                .border(1.dp, RegisterBorder, RoundedCornerShape(14.dp))
                                .clickable { viewModel.selectTask(task); taskPickerOpen = false }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(task.name, color = RegisterText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                if (task.description.isNotBlank()) {
                                    Text(task.description, color = RegisterMuted, fontSize = 11.sp, maxLines = 2)
                                }
                            }
                            Text("${task.estimatedMinutes / 60} h", color = RegisterMuted, fontSize = 12.sp)
                        }
                        if (workspace.isAdmin) {
                            Row {
                                TextButton(onClick = {
                                    viewModel.resetTaskState()
                                    taskToEdit = task
                                    newTaskName = task.name
                                    newTaskDescription = task.description
                                    newTaskHours = (task.estimatedMinutes / 60).toString()
                                    taskPickerOpen = false
                                    createTaskOpen = true
                                }) { Text("Editar", color = RegisterTeal) }
                                TextButton(onClick = {
                                    taskPickerOpen = false
                                    taskToDelete = task
                                }) { Text("Eliminar", color = DeepSourceColor_FFE43939) }
                            }
                        }
                    }
                }
                androidx.compose.material3.HorizontalDivider(color = RegisterBorder)
                if (workspace.isAdmin) TextButton(
                    onClick = {
                        viewModel.resetTaskState()
                        taskToEdit = null
                        newTaskName = ""
                        newTaskDescription = ""
                        newTaskHours = "1"
                        taskPickerOpen = false
                        createTaskOpen = true
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("+ Crear nueva tarea", color = RegisterTeal, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    if (workspace.isAdmin) taskToDelete?.let { task ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { taskToDelete = null },
            title = { Text("Eliminar tarea") },
            text = { Text("¿Eliminar \"${task.name}\" del catálogo? Sus horas se conservan.") },
            confirmButton = {
                TextButton(onClick = {
                    taskToDelete = null
                    viewModel.deleteTask(task)
                }) { Text("Eliminar") }
            },
            dismissButton = { TextButton(onClick = { taskToDelete = null }) { Text("Cancelar") } }
        )
    }
    if (createTaskOpen && workspace.isAdmin) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { if (!taskState.isSaving) createTaskOpen = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(taskDialogShape)
                    .background(RegisterSurface.copy(alpha = 0.52f))
                    .border(1.dp, RegisterBorder, taskDialogShape)
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(if (taskToEdit == null) "Nueva tarea" else "Editar tarea", color = RegisterText, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Text("Organiza el trabajo dentro de tu proyecto.", color = RegisterMuted, fontSize = 12.sp)
                androidx.compose.material3.OutlinedTextField(
                    value = newTaskName, onValueChange = { newTaskName = it },
                    label = { Text("Nombre de la tarea") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp), colors = taskFieldColors
                )
                androidx.compose.material3.OutlinedTextField(
                    value = newTaskDescription, onValueChange = { newTaskDescription = it },
                    label = { Text("Descripción") },
                    modifier = Modifier.fillMaxWidth(), maxLines = 3,
                    shape = RoundedCornerShape(14.dp), colors = taskFieldColors
                )
                androidx.compose.material3.OutlinedTextField(
                    value = newTaskHours, onValueChange = { newTaskHours = it.filter(Char::isDigit) },
                    label = { Text("Horas estimadas") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(14.dp), colors = taskFieldColors
                )
                taskState.error?.let { Text(it, color = DeepSourceColor_FFE43939, fontSize = 12.sp) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { createTaskOpen = false }, enabled = !taskState.isSaving, modifier = Modifier.weight(1f)) {
                        Text("Cancelar", color = RegisterMuted)
                    }
                    Button(
                        onClick = {
                            viewModel.createTask(newTaskName, newTaskDescription, newTaskHours.toIntOrNull() ?: 0, taskToEdit)
                        },
                        enabled = !taskState.isSaving && newTaskName.isNotBlank() && (newTaskHours.toIntOrNull() ?: 0) in 1..100000,
                        modifier = Modifier.weight(1.4f).height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = RegisterAction)
                    ) {
                        Text(
                            if (taskState.isSaving) "Guardando..." else if (taskToEdit == null) "Crear tarea" else "Guardar cambios",
                            color = RegisterText, fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            RegisterHeader()

            if (showHistoryTabs) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                    onCatalog?.let { goBack ->
                        TextButton(onClick = goBack) {
                            Text("Volver al catálogo", color = RegisterTeal)
                        }
                    }

                    Row(
                        modifier = Modifier.    selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(false to "Nuevo registro", true to "Mis horas").forEach { (history, label) ->
                            val selected = showHistory == history
                            val shape = RoundedCornerShape(50)

                            Surface(
                                modifier = Modifier.clip(shape).selectable(
                                    selected = selected,
                                    role = Role.Tab,
                                    onClick = { showHistory = history }
                                ),
                                shape = shape,
                                color = if (selected) RegisterAction else DeepSourceColor_08FFFFFF,
                                border = if (selected) null else BorderStroke(1.dp, RegisterBorder)
                            ) {
                                Text(
                                    text = label,
                                    color = if (selected) RegisterText else RegisterMuted,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (showHistory) {
                RegistrationHistory(
                    workspace = workspace,
                    error = catalogError,
                    onRefresh = viewModel::refreshCatalog,
                    modifier = Modifier.weight(1f)
                )
            } else Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 132.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 900.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("NUEVO REGISTRO", color = RegisterTeal, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("${user?.name ?: "usuario"}", color = RegisterText, fontSize = 28.sp, lineHeight = 34.sp)
                    }
                    if (workspace.isLoading) Text("Cargando datos...", color = RegisterMuted, fontSize = 12.sp)
                    if (offerNotificationPermission) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Recibe un aviso al guardar horas.", color = RegisterMuted, fontSize = 12.sp)
                            TextButton(onClick = {
                                permissionStore.markRequested()
                                offerNotificationPermission = false
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }) { Text("Activar notificaciones", color = RegisterTeal, fontSize = 12.sp) }
                        }
                    }
                    if (project != null) {
                        SelectedProjectCard(project, workspace.projects.indexOfFirst { it.id == project.id }, onClick = { projectPickerOpen = true })
                    }
                    DateField(date) {
                        datePickerOpen = true
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        DurationFields(form.hours, form.minutes, openDurationPicker, form.durationError != null)
                        form.durationError?.let { error ->
                            Text(text = error, color = RegisterError, fontSize = 12.sp)
                        }
                    }
                    DurationSummary(form.hours, form.minutes)
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("Tarea del proyecto", color = RegisterMuted, fontSize = 12.sp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(DeepSourceColor_90142035)
                                .border(1.dp, RegisterBorder, RoundedCornerShape(18.dp))
                                .clickable { taskPickerOpen = true }
                                .heightIn(min = 54.dp)
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = if (form.selectedTaskId == null) "Seleccionar tarea" else form.task,
                                color = if (form.selectedTaskId == null) RegisterMuted else RegisterText,
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Text("⌄", color = RegisterTeal, fontSize = 24.sp)
                        }
                    }
                    if (form.selectedTaskId != null) {
                        val chosen = workspace.tasks.firstOrNull { it.id == form.selectedTaskId }
                        if (chosen != null) {
                            val used = workspace.timeEntries.filter { it.taskId == chosen.id }.sumOf { it.durationMinutes }
                            Text("Avance: ${used / 60} h de ${chosen.estimatedMinutes / 60} h estimadas",
                                color = RegisterMuted, fontSize = 12.sp)
                        }
                    }
                    RegisterTextField(
                        "Descripción del registro", form.description, viewModel::setDescription,
                        Modifier.fillMaxWidth(), KeyboardType.Text
                    )
                    (form.message ?: workspace.error ?: catalogError)?.let { Text(it, color = if (form.isError || workspace.error != null || catalogError != null) DeepSourceColor_FFE43939 else RegisterTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                    Button(
                        onClick = viewModel::saveTimeEntry,
                        enabled = form.isValid && !form.isSaving && form.receipt == null && !workspace.isLoading && project != null && user != null,
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RegisterAction,
                            contentColor = Color.White,
                            disabledContainerColor = DeepSourceColor_FF365B61,
                            disabledContentColor = DeepSourceColor_FFAEB9D0
                        )
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Guardar registro", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            CheckGlyph()
                        }
                    }
                }
            }
        }
        // Calendario DeepSource: reemplaza el selector nativo de Android.
        if (datePickerOpen) {
            val datePolicy = RegistrationDates()
            val today = datePolicy.today
            val previousWeekMonday = datePolicy.earliest
            LaunchedEffect(previousWeekMonday.year, today.year) {
                viewModel.loadHolidays(previousWeekMonday.year..today.year)
            }
            val selectedDateForPicker = if (datePolicy.allows(date)) date else generateSequence(today) { it.minusDays(1) }
                .first(datePolicy::allows)

            val datePickerState = rememberDatePickerState(
                initialSelectedDateMillis = selectedDateForPicker
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant()
                    .toEpochMilli(),
                yearRange = previousWeekMonday.year..today.year,
                selectableDates = object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                        val selected = Instant.ofEpochMilli(utcTimeMillis)
                            .atZone(ZoneOffset.UTC)
                            .toLocalDate()
                        return datePolicy.allows(selected)
                    }

                    override fun isSelectableYear(year: Int): Boolean {
                        return year in previousWeekMonday.year..today.year
                    }
                }
            )

            Dialog(
                onDismissRequest = {
                    datePickerOpen = false
                },
                properties = DialogProperties(
                    usePlatformDefaultWidth = false
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(DeepSourceColor_FF0C1529)
                        .border(
                            1.dp,
                            RegisterBorder,
                            RoundedCornerShape(24.dp)
                        )
                        .padding(bottom = 12.dp)
                ) {

                    DatePicker(
                        state = datePickerState,
                        showModeToggle = false,
                        title = {
                            Text(
                                text = "SELECCIONAR FECHA",
                                color = RegisterTeal,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(start = 24.dp, top = 20.dp)
                            )
                        },
                        colors = DatePickerDefaults.colors(
                            containerColor = DeepSourceColor_FF0C1529,
                            titleContentColor = RegisterTeal,
                            headlineContentColor = RegisterText,
                            weekdayContentColor = RegisterMuted,
                            subheadContentColor = RegisterText,
                            navigationContentColor = RegisterTeal,
                            yearContentColor = RegisterText,
                            currentYearContentColor = RegisterTeal,
                            selectedYearContentColor = Color.White,
                            selectedYearContainerColor = RegisterAction,
                            dayContentColor = RegisterText,
                            selectedDayContentColor = Color.White,
                            selectedDayContainerColor = RegisterAction,
                            todayContentColor = RegisterTeal,
                            todayDateBorderColor = RegisterTeal
                        )
                    )
                    val selectedHoliday = datePickerState.selectedDateMillis?.let { millis ->
                        holidays[Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()]
                    }
                    selectedHoliday?.let {
                        Text("Feriado nacional: $it", color = RegisterTeal, fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 24.dp))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { datePickerOpen = false }) {
                            Text("Cancelar", color = RegisterMuted)
                        }
                        TextButton(
                            onClick = {
                                datePickerState.selectedDateMillis?.let { millis ->
                                    val selectedDate = Instant.ofEpochMilli(millis)
                                        .atZone(ZoneOffset.UTC)
                                        .toLocalDate()
                                    viewModel.setDate(selectedDate.toString())
                                }
                                datePickerOpen = false
                            },
                            enabled = datePickerState.selectedDateMillis != null
                        ) {
                            Text(
                                "Confirmar",
                                color = if (datePickerState.selectedDateMillis != null)
                                    RegisterTeal else RegisterSubtle,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        if (projectPickerOpen) {
            Dialog(onDismissRequest = { projectPickerOpen = false }) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(DeepSourceColor_FF0C1529)
                        .border(1.dp, RegisterBorder, RoundedCornerShape(24.dp))
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Cambiar proyecto", color = RegisterText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Selecciona el proyecto para este registro.", color = RegisterMuted, fontSize = 13.sp)
                    Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        workspace.projects.filterNot { it.archived }.forEachIndexed { index, option ->
                            val iconRes = projectIconForIndex(option.iconIndex)
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (option.id == project?.id) DeepSourceColor_3039BFAF else DeepSourceColor_12FFFFFF)
                                    .border(1.dp, if (option.id == project?.id) RegisterTeal else RegisterBorder, RoundedCornerShape(14.dp))
                                    .clickable {
                                        viewModel.selectProject(option.id)
                                        projectPickerOpen = false
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                androidx.compose.foundation.Image(
                                    painter = painterResource(iconRes),
                                    contentDescription = null,
                                    modifier = Modifier.size(42.dp),
                                    contentScale = ContentScale.Fit
                                )
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(option.name, color = RegisterText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Text(option.description, color = RegisterMuted, fontSize = 12.sp, maxLines = 2)
                                }
                                if (option.id == project?.id) Text("✓", color = RegisterTeal, fontSize = 18.sp)
                            }
                        }
                    }
                    TextButton(onClick = { projectPickerOpen = false }, modifier = Modifier.align(Alignment.End)) {
                        Text("Cancelar", color = RegisterTeal)
                    }
                }
            }
        }
        if (durationPickerOpen) {
            Dialog(onDismissRequest = { durationPickerOpen = false }) {
                val dialogShape = RoundedCornerShape(24.dp)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color.Transparent,
                    contentColor = RegisterText,
                    shape = dialogShape,
                    shadowElevation = 2.dp
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(dialogShape)
                            .background(DeepSourceColor_FF0C1529, dialogShape)
                            .border(1.dp, RegisterBorder, dialogShape)
                    ) {
                        DurationPickerDialog(
                            step = durationPickerStep,
                            hours = pendingHours,
                            minutes = pendingMinutes,
                            onHoursChange = { pendingHours = it },
                            onMinutesChange = { pendingMinutes = it },
                            onCancel = { durationPickerOpen = false },
                            onContinue = { durationPickerStep = DurationPickerStep.Minutes },
                            onBack = { durationPickerStep = DurationPickerStep.Hours },
                            onConfirm = {
                                viewModel.setHours(pendingHours.toPickerValue())
                                viewModel.setMinutes(pendingMinutes.toPickerValue())
                                viewModel.markDurationTouched()
                                durationPickerOpen = false
                            }
                        )
                    }
                }
            }
        }
        form.receipt?.let { receipt ->
            TimeReceiptDialog(receipt) {
                viewModel.acceptReceipt()
                if (showHistoryTabs) showHistory = true else onProjects()
            }
        }
    }
}

@Composable
private fun RegisterAmbientBackground() {
    Canvas(Modifier.fillMaxSize()) {
        drawCircle(
            brush = Brush.radialGradient(listOf(DeepSourceColor_462E73E6, Color.Transparent), Offset(size.width * 1.05f, -size.height * .05f), size.width * .90f),
            radius = size.width * .90f,
            center = Offset(size.width * 1.05f, -size.height * .05f)
        )
        drawCircle(
            brush = Brush.radialGradient(listOf(DeepSourceColor_4A4F33C4, Color.Transparent), Offset(-size.width * .22f, size.height * .56f), size.width),
            radius = size.width,
            center = Offset(-size.width * .22f, size.height * .56f)
        )
    }
}

@Composable
private fun RegisterHeader() {
    var currentTime by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            currentTime = LocalTime.now()
            delay(1000L)
        }
    }
    val clockFormat = remember { DateTimeFormatter.ofPattern("HH:mm:ss") }
    Row(
        modifier = Modifier.fillMaxWidth().height(72.dp).background(DeepSourceColor_08FFFFFF).border(1.dp, Color.Transparent).padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        androidx.compose.foundation.Image(
            painter = painterResource(R.drawable.deepsource_logo),
            contentDescription = "Deep Source",
            modifier = Modifier.width(108.dp).height(33.dp),
            contentScale = ContentScale.Fit
        )
        Row(
            Modifier.height(34.dp).clip(CircleShape).background(DeepSourceColor_1F42C7B8).border(1.dp, DeepSourceColor_4D42C7B8, CircleShape).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TimerGlyph(16.dp, RegisterTeal)
            Text(currentTime.format(clockFormat), color = RegisterTeal, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun projectIconForIndex(projectIndex: Int): Int = ProjectIcons.resource(projectIndex)

@Composable
private fun SelectedProjectCard(project: Project, projectIndex: Int, onClick: () -> Unit) {
    val iconRes = projectIconForIndex(project.iconIndex)
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("Proyecto", color = RegisterMuted, fontSize = 12.sp)
        Row(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(DeepSourceColor_90142035)
                .border(1.dp, RegisterBorder, RoundedCornerShape(18.dp))
                .clickable(onClick = onClick)
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.foundation.Image(
                painter = painterResource(iconRes),
                contentDescription = "Icono de ${project.name}",
                modifier = Modifier.size(48.dp),
                contentScale = ContentScale.Fit
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(project.name, color = RegisterText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(project.description, color = RegisterMuted, fontSize = 12.sp, lineHeight = 17.sp)
            }
            Text("⌄", color = RegisterTeal, fontSize = 24.sp)
        }
    }
}

@Composable
private fun DateField(date: LocalDate, onClick: () -> Unit) {
    val formatter = remember { DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", Locale("es", "CL")) }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("Fecha", color = RegisterMuted, fontSize = 12.sp)
        Row(
            modifier = Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp)).background(DeepSourceColor_90142035).border(1.dp, RegisterBorder, RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CalendarGlyph()
            Text(date.format(formatter), color = RegisterText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            DownGlyph()
        }
    }
}

private enum class FieldIcon { Task, None }

@Composable
private fun RegisterTextField(
    label: String, value: String, onValueChange: (String) -> Unit,
    modifier: Modifier, keyboardType: KeyboardType, icon: FieldIcon = FieldIcon.None,
    onTouched: () -> Unit = {}, errorMessage: String? = null
) {
    var wasFocused by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(label, color = RegisterMuted, fontSize = 12.sp)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .onFocusChanged { focusState ->
                    if (focusState.isFocused) {
                        wasFocused = true
                    } else if (wasFocused) {
                        wasFocused = false
                        onTouched()
                    }
                }
                .fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp))
                .background(DeepSourceColor_90142035)
                .border(1.dp, if (errorMessage != null) RegisterError else RegisterBorder, RoundedCornerShape(14.dp)),
            textStyle = TextStyle(color = RegisterText, fontSize = 15.sp),
            cursorBrush = SolidColor(RegisterText),
            singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = keyboardType),
            decorationBox = { inner ->
                Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (icon) {
                        FieldIcon.Task -> TaskGlyph()
                        FieldIcon.None -> Unit
                    }
                    Box(Modifier.weight(1f)) { inner() }
                }
            }
        )
        if (errorMessage != null) {
            Text(text = errorMessage, color = RegisterError, fontSize = 12.sp)
        }
    }
}

@Composable
private fun DurationFields(hours: String, minutes: String, onClick: () -> Unit, hasError: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DurationSelectionField("Horas", hours, Modifier.weight(1f), onClick, hasError)
        DurationSelectionField("Minutos", minutes, Modifier.weight(1f), onClick, hasError)
    }
}

@Composable
private fun DurationSelectionField(label: String, value: String, modifier: Modifier, onClick: () -> Unit, hasError: Boolean) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(label, color = RegisterMuted, fontSize = 12.sp)
        Row(
            Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp))
                .background(DeepSourceColor_90142035)
                .border(1.dp, if (hasError) RegisterError else RegisterBorder, RoundedCornerShape(14.dp))
                .clickable(onClick = onClick).padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(value.toIntOrNull()?.coerceAtLeast(0)?.toPickerValue() ?: "00", color = RegisterText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            DownGlyph()
        }
    }
}

@Composable
private fun DurationPickerDialog(
    step: DurationPickerStep,
    hours: Int,
    minutes: Int,
    onHoursChange: (Int) -> Unit,
    onMinutesChange: (Int) -> Unit,
    onCancel: () -> Unit,
    onContinue: () -> Unit,
    onBack: () -> Unit,
    onConfirm: () -> Unit
) {
    val selectingHours = step == DurationPickerStep.Hours
    val value = if (selectingHours) hours else minutes
    val max = if (selectingHours) 23 else 59
    Column(
        Modifier.fillMaxWidth().padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (selectingHours) "Seleccionar horas" else "Seleccionar minutos", color = RegisterText, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
            Text(if (selectingHours) "Paso 1 de 2" else "Paso 2 de 2", color = RegisterSubtle, fontSize = 12.sp)
        }
        WheelNumberPicker(
            value = value,
            maxValue = max,
            onValueChange = if (selectingHours) onHoursChange else onMinutesChange
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(
                onClick = if (selectingHours) onCancel else onBack,
                modifier = Modifier.weight(1f).height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = RegisterMuted)
            ) {
                Text(if (selectingHours) "Cancelar" else "Atrás", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Button(
                onClick = if (selectingHours) onContinue else onConfirm,
                modifier = Modifier.weight(1f).height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = RegisterAction, contentColor = Color.White)
            ) {
                Text(if (selectingHours) "Continuar" else "Confirmar", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun WheelNumberPicker(value: Int, maxValue: Int, onValueChange: (Int) -> Unit) {
    key(maxValue) {
        val itemHeight = 48.dp
        val rangeSize = maxValue + 1
        val virtualItemCount = Int.MAX_VALUE
        val middleIndex = virtualItemCount / 2
        val initialIndex = middleIndex - (middleIndex % rangeSize) + value
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
        val flingBehavior = rememberSnapFlingBehavior(listState)

        LaunchedEffect(listState) {
            snapshotFlow {
                val layout = listState.layoutInfo
                val viewportCenter = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                layout.visibleItemsInfo.minByOrNull { item ->
                    abs((item.offset + item.size / 2) - viewportCenter)
                }?.index?.mod(rangeSize)
            }.collect { selected ->
                selected?.let(onValueChange)
            }
        }

        Box(
            Modifier
                .fillMaxWidth()
                .height(168.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(DeepSourceColor_12FFFFFF, RoundedCornerShape(20.dp))
                .border(1.dp, RegisterBorder, RoundedCornerShape(20.dp)),
            contentAlignment = Alignment.Center
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                flingBehavior = flingBehavior,
                contentPadding = PaddingValues(vertical = 60.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                items(virtualItemCount, key = { it }) { visualIndex ->
                    val item = visualIndex % rangeSize
                    val distance = abs(item - value).let { minOf(it, rangeSize - it) }
                    val emphasis = when (distance) {
                        0 -> RegisterText
                        1 -> RegisterMuted
                        else -> RegisterSubtle.copy(alpha = .55f)
                    }
                    Text(
                        item.toPickerValue(),
                        color = emphasis,
                        fontSize = if (item == value) 28.sp else 18.sp,
                        fontWeight = if (item == value) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.height(itemHeight).fillMaxWidth().wrapContentHeight(Alignment.CenterVertically),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
            Box(
                Modifier.fillMaxWidth().height(itemHeight).background(DeepSourceColor_1939BFAF).border(1.dp, RegisterTeal, RoundedCornerShape(12.dp))
            )
        }
    }
}

private fun Int.toPickerValue(): String = toString().padStart(2, '0')

@Composable
private fun DurationSummary(hours: String, minutes: String) {
    val hoursText = hours.ifBlank { "0" }
    val minutesText = minutes.ifBlank { "00" }.padStart(2, '0')
    Row(
        Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(20.dp)).background(DeepSourceColor_90142035).border(1.dp, DeepSourceColor_4D42C7B8, RoundedCornerShape(20.dp)).padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Duración del registro", color = RegisterMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text("$hoursText h $minutesText min", color = RegisterText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.size(42.dp).background(RegisterAction, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) { TimerGlyph(21.dp, Color.White) }
    }
}


@Composable private fun ProjectSymbol(color: Color) { Canvas(Modifier.size(42.dp)) { drawCircle(color.copy(alpha = .18f), size.minDimension / 2); drawCircle(color, size.minDimension * .12f, Offset(size.width * .33f, size.height * .35f)); drawCircle(color, size.minDimension * .12f, Offset(size.width * .65f, size.height * .35f)); drawCircle(color, size.minDimension * .12f, Offset(size.width * .50f, size.height * .66f)) } }
@Composable private fun TimerGlyph(glyphSize: androidx.compose.ui.unit.Dp, color: Color) { Canvas(Modifier.size(glyphSize)) { val stroke = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round); drawCircle(color, size.minDimension * .38f, style = stroke); drawLine(color, Offset(size.width / 2, size.height * .29f), Offset(size.width / 2, size.height * .53f), 1.8.dp.toPx(), StrokeCap.Round); drawLine(color, Offset(size.width / 2, size.height * .53f), Offset(size.width * .67f, size.height * .53f), 1.8.dp.toPx(), StrokeCap.Round) } }
@Composable private fun TaskGlyph() { Canvas(Modifier.size(18.dp)) { val stroke = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round); drawRoundRect(RegisterMuted, Offset(size.width * .14f, size.height * .16f), Size(size.width * .72f, size.height * .68f), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()), stroke); drawLine(RegisterMuted, Offset(size.width * .31f, size.height * .39f), Offset(size.width * .68f, size.height * .39f), 1.7.dp.toPx(), StrokeCap.Round); drawLine(RegisterMuted, Offset(size.width * .31f, size.height * .60f), Offset(size.width * .57f, size.height * .60f), 1.7.dp.toPx(), StrokeCap.Round) } }
@Composable private fun CalendarGlyph() { Canvas(Modifier.size(18.dp)) { val stroke = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round); drawRoundRect(RegisterMuted, Offset(size.width * .13f, size.height * .19f), Size(size.width * .74f, size.height * .67f), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()), stroke); drawLine(RegisterMuted, Offset(size.width * .13f, size.height * .42f), Offset(size.width * .87f, size.height * .42f), 1.7.dp.toPx()); drawLine(RegisterMuted, Offset(size.width * .35f, size.height * .10f), Offset(size.width * .35f, size.height * .30f), 1.7.dp.toPx(), StrokeCap.Round); drawLine(RegisterMuted, Offset(size.width * .65f, size.height * .10f), Offset(size.width * .65f, size.height * .30f), 1.7.dp.toPx(), StrokeCap.Round) } }
@Composable private fun DownGlyph() { Canvas(Modifier.size(16.dp)) { drawLine(RegisterMuted, Offset(size.width * .25f, size.height * .38f), Offset(size.width * .50f, size.height * .63f), 1.8.dp.toPx(), StrokeCap.Round); drawLine(RegisterMuted, Offset(size.width * .50f, size.height * .63f), Offset(size.width * .75f, size.height * .38f), 1.8.dp.toPx(), StrokeCap.Round) } }
@Composable private fun ChevronGlyph() { Canvas(Modifier.size(20.dp)) { drawLine(RegisterMuted, Offset(size.width * .38f, size.height * .22f), Offset(size.width * .64f, size.height * .50f), 1.8.dp.toPx(), StrokeCap.Round); drawLine(RegisterMuted, Offset(size.width * .64f, size.height * .50f), Offset(size.width * .38f, size.height * .78f), 1.8.dp.toPx(), StrokeCap.Round) } }
@Composable private fun CheckGlyph() { Canvas(Modifier.size(18.dp)) { drawLine(Color.White, Offset(size.width * .18f, size.height * .52f), Offset(size.width * .42f, size.height * .74f), 1.9.dp.toPx(), StrokeCap.Round); drawLine(Color.White, Offset(size.width * .42f, size.height * .74f), Offset(size.width * .82f, size.height * .25f), 1.9.dp.toPx(), StrokeCap.Round) } }
@Composable
private fun RegistrationHistory(
    workspace: WorkspaceUiState,
    error: String?,
    onRefresh: () -> Unit,
    modifier: Modifier
) {
    val projects = workspace.projects.associateBy { it.id }
    val tasks = workspace.tasks.associateBy { it.id }

    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            TextButton(onClick = onRefresh) {
                Text("Actualizar", color = RegisterTeal)
            }
            when {
                error != null -> Text(error, color = RegisterError)
                workspace.isLoading -> Text("Cargando horas…", color = RegisterMuted)
                workspace.timeEntries.isEmpty() ->
                    Text("Todavía no tienes horas registradas.", color = RegisterMuted)
            }
        }

        items(workspace.timeEntries, key = { it.id }) { entry ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = DeepSourceColor_90142035,
                border = BorderStroke(1.dp, RegisterBorder)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = projects[entry.projectId]?.name ?: entry.projectId,
                        color = RegisterText,
                        fontWeight = FontWeight.SemiBold
                    )
                    entry.taskId?.let { taskId ->
                        Text(tasks[taskId]?.name ?: taskId, color = RegisterMuted)
                    }
                    Text("${entry.date} · ${entry.durationMinutes} min", color = RegisterTeal)
                    if (entry.note.isNotBlank()) {
                        Text(entry.note, color = RegisterMuted)
                    }
                }
            }
        }
    }
}