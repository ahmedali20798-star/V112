package com.canon.multicampro.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import com.canon.multicampro.data.network.CameraDiscovery
import com.canon.multicampro.data.network.DiscoveryResult
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowManager
import android.view.ViewTreeObserver
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import com.canon.multicampro.domain.model.WifiConnectionPlan
import com.canon.multicampro.domain.model.CameraProtocol
import com.canon.multicampro.domain.model.CameraSlotState
import com.canon.multicampro.domain.model.ConnectionPhase
import com.canon.multicampro.ui.theme.ChampagneAccent
import com.canon.multicampro.ui.theme.FocusCyan
import com.canon.multicampro.ui.theme.StudioBorder
import com.canon.multicampro.ui.theme.StudioIvory
import com.canon.multicampro.ui.theme.StudioMuted
import com.canon.multicampro.ui.theme.StudioObsidian
import com.canon.multicampro.ui.theme.StudioSurface
import com.canon.multicampro.ui.theme.TallyRed

@Composable
fun CameraStudioScreen(viewModel: MultiCamViewModel) {
    val slots by viewModel.slots.collectAsState()
    val isMasterRec by viewModel.isMasterRecording.collectAsState()
    val thermal by viewModel.thermalState.collectAsState()
    val takeLogs by viewModel.takeLogs.collectAsState()
    val csvPreview by viewModel.exportedCsvPreview.collectAsState()
    val commandMessage by viewModel.commandMessage.collectAsState()

    var editingSlotIndex by remember { mutableStateOf<Int?>(null) }
    var expandedSlot by rememberSaveable { mutableStateOf<Int?>(null) }
    var cleanView by rememberSaveable { mutableStateOf(false) }
    var minimalView by rememberSaveable { mutableStateOf(false) }
    val pendingSlots by viewModel.pendingSlots.collectAsState()
    var fillScreen by rememberSaveable { mutableStateOf(true) }
    var keepEffectsInClean by rememberSaveable { mutableStateOf(false) }
    var controlsSlot by remember { mutableStateOf<Int?>(null) }
    var exposureKey by remember { mutableStateOf("iso") }
    fun openControls(idx: Int, key: String = "iso") {
        exposureKey = key
        controlsSlot = idx
    }
    var monitorOptions by remember { mutableStateOf(List(4) { MonitorOptions() }) }
    fun updateOptions(idx: Int, options: MonitorOptions) {
        monitorOptions = monitorOptions.toMutableList().also { it[idx] = options }
    }
    val selected = expandedSlot
    ImmersiveMonitor(enabled = selected != null)
    fun closeFullscreen() {
        cleanView = false
        minimalView = false
        expandedSlot = null
    }
    BackHandler(enabled = selected != null) {
        if (cleanView) cleanView = false else closeFullscreen()
    }
    if (selected != null) {
        val slot = slots[selected]
        CameraMonitorTile(slot, Modifier.fillMaxSize(),
            onConfigure = { editingSlotIndex = selected },
            onToggleSync = { viewModel.toggleMasterSelection(selected) },
            onTouchAf = { x, y -> viewModel.triggerTouchAf(selected, x, y) },
            onAckAlarm = { viewModel.acknowledgeRecAlarm(selected) },
            onExpand = { closeFullscreen() }, onControls = { openControls(selected) },
            minimalView = minimalView, onToggleMinimal = { minimalView = !minimalView },
            pending = selected in pendingSlots,
            onRecord = { viewModel.setIndividualRecord(selected, !slot.telemetry.isRecording) },
            onApplyExposure = { key, value -> viewModel.setIndividualExposure(selected, key, value) },
            options = monitorOptions[selected], expanded = true,
            cleanView = cleanView, fillScreen = fillScreen,
            keepEffectsInClean = keepEffectsInClean,
            onToggleClean = { cleanView = !cleanView },
            onToggleFill = { fillScreen = !fillScreen },
            onToggleKeepEffects = { keepEffectsInClean = !keepEffectsInClean },
            onOptionsChanged = { updateOptions(selected, it) })
    } else {

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioObsidian)
            .padding(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(StudioSurface, RoundedCornerShape(8.dp))
                .border(1.dp, StudioBorder, RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(if (isMasterRec) TallyRed else FocusCyan, CircleShape)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "CANON MULTICAM PRO v5.0.1 DEV",
                    color = StudioIvory,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    letterSpacing = 1.2.sp
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "THERMAL: ${thermal.label}",
                    color = ChampagneAccent,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { viewModel.generateCsvExport() },
                    border = BorderStroke(1.dp, StudioBorder)
                ) {
                    Text("TAKES (${takeLogs.size}) CSV", color = StudioIvory, fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = { viewModel.triggerMasterShutter() },
                    border = BorderStroke(1.dp, FocusCyan)
                ) {
                    Text("SYNC SHUTTER", color = FocusCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { viewModel.toggleMasterRecord() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isMasterRec) TallyRed else Color(0xFF2A1215)
                    )
                ) {
                    Text(
                        text = if (isMasterRec) "STOP ALL REC" else "SYNC REC ALL",
                        color = StudioIvory,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CameraMonitorTile(
                    slot = slots[0],
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onConfigure = { editingSlotIndex = 0 },
                    onToggleSync = { viewModel.toggleMasterSelection(0) },
                    onTouchAf = { x, y -> viewModel.triggerTouchAf(0, x, y) },
                    onAckAlarm = { viewModel.acknowledgeRecAlarm(0) },
                    onExpand = { expandedSlot = 0 }, onControls = { openControls(0) }, options = monitorOptions[0]
                )
                CameraMonitorTile(
                    slot = slots[1],
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onConfigure = { editingSlotIndex = 1 },
                    onToggleSync = { viewModel.toggleMasterSelection(1) },
                    onTouchAf = { x, y -> viewModel.triggerTouchAf(1, x, y) },
                    onAckAlarm = { viewModel.acknowledgeRecAlarm(1) },
                    onExpand = { expandedSlot = 1 }, onControls = { openControls(1) }, options = monitorOptions[1]
                )
            }
            Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CameraMonitorTile(
                    slot = slots[2],
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onConfigure = { editingSlotIndex = 2 },
                    onToggleSync = { viewModel.toggleMasterSelection(2) },
                    onTouchAf = { x, y -> viewModel.triggerTouchAf(2, x, y) },
                    onAckAlarm = { viewModel.acknowledgeRecAlarm(2) },
                    onExpand = { expandedSlot = 2 }, onControls = { openControls(2) }, options = monitorOptions[2]
                )
                CameraMonitorTile(
                    slot = slots[3],
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onConfigure = { editingSlotIndex = 3 },
                    onToggleSync = { viewModel.toggleMasterSelection(3) },
                    onTouchAf = { x, y -> viewModel.triggerTouchAf(3, x, y) },
                    onAckAlarm = { viewModel.acknowledgeRecAlarm(3) },
                    onExpand = { expandedSlot = 3 }, onControls = { openControls(3) }, options = monitorOptions[3]
                )
            }
        }
    }

    }
    controlsSlot?.let { idx ->
        IndividualCameraControls(slots[idx], viewModel, initialKey = exposureKey) { controlsSlot = null }
    }

    editingSlotIndex?.let { idx ->
        ConnectCameraDialog(
            slot = slots[idx],
            onDismiss = { editingSlotIndex = null },
            onConnect = { label, host, port, proto, user, pass ->
                viewModel.connectCamera(idx, label, host, port, proto, user, pass)
                editingSlotIndex = null
            },
            onDisconnect = {
                viewModel.disconnectCamera(idx)
                editingSlotIndex = null
            }
        )
    }

    if (!cleanView) commandMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissCommandMessage() },
            title = { Text("Camera command") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { viewModel.dismissCommandMessage() }) { Text("OK") } }
        )
    }

    if (!cleanView) csvPreview?.let { csv ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissCsvExport() },
            containerColor = StudioSurface,
            title = { Text("Premiere Pro / Resolve Markers CSV", color = StudioIvory) },
            text = {
                Text(
                    text = csv.ifBlank { "No takes logged yet." },
                    color = StudioMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissCsvExport() }) {
                    Text("CLOSE", color = FocusCyan)
                }
            }
        )
    }
}

@Composable
private fun CameraMonitorTile(
    slot: CameraSlotState,
    modifier: Modifier = Modifier,
    onConfigure: () -> Unit,
    onToggleSync: () -> Unit,
    onTouchAf: (Float, Float) -> Unit,
    onAckAlarm: () -> Unit,
    onExpand: () -> Unit,
    onControls: () -> Unit,
    options: MonitorOptions,
    expanded: Boolean = false,
    cleanView: Boolean = false,
    fillScreen: Boolean = false,
    keepEffectsInClean: Boolean = false,
    onToggleClean: () -> Unit = {},
    onToggleFill: () -> Unit = {},
    onToggleKeepEffects: () -> Unit = {},
    onOptionsChanged: (MonitorOptions) -> Unit = {},
    minimalView: Boolean = false,
    onToggleMinimal: () -> Unit = {},
    pending: Boolean = false,
    onRecord: () -> Unit = {},
    onApplyExposure: (String, String) -> Unit = { _, _ -> }
) {
    val borderColor = when {
        slot.unexpectedRecStopAlarm -> TallyRed
        slot.telemetry.isRecording -> TallyRed
        slot.phase == ConnectionPhase.LIVE -> FocusCyan.copy(alpha = 0.6f)
        else -> StudioBorder
    }

    val crop = expanded && fillScreen
    val showEffects = !cleanView || keepEffectsInClean
    val processingOptions = (if (showEffects) options else MonitorOptions()).copy(guide = FrameGuide.OFF, grid = false)
    val latestOptions = rememberUpdatedState(processingOptions)
    val latestFrame = rememberUpdatedState(slot.lastFrameJpeg)
    val latestSlot = rememberUpdatedState(slot)
    val latestExpand = rememberUpdatedState(onExpand)
    val latestConfigure = rememberUpdatedState(onConfigure)
    val latestTouchAf = rememberUpdatedState(onTouchAf)
    val latestToggleClean = rememberUpdatedState(onToggleClean)
    var decodedFrame by remember(slot.host) { mutableStateOf<ImageBitmap?>(null) }
    val latestBitmap = rememberUpdatedState(decodedFrame)
    // Changing visibility/scale never restarts the stream or the frame collector.
    LaunchedEffect(slot.host, slot.slotIndex) {
        snapshotFlow { latestFrame.value to latestOptions.value }.conflate().collect { (bytes, frameOptions) ->
            if (bytes == null) {
                decodedFrame = null
            } else {
                val decoded = withContext(Dispatchers.Default) {
                    try { decodeMonitorFrame(bytes, frameOptions) } catch (_: IllegalArgumentException) { null }
                }
                if (decoded != null) decodedFrame = decoded
            }
        }
    }
    val shape = RoundedCornerShape(if (expanded) 0.dp else 8.dp)
    Surface(
        modifier = if (expanded) modifier else modifier.border(if (slot.telemetry.isRecording) 2.dp else 1.dp, borderColor, shape),
        color = if (expanded) Color.Black else StudioSurface,
        shape = shape
    ) {
        Box(
            modifier = Modifier.fillMaxSize().clipToBounds()
                .pointerInput(slot.slotIndex, expanded, cleanView, crop) {
                    detectTapGestures(onDoubleTap = {
                        if (expanded) latestToggleClean.value() else latestExpand.value()
                    }, onTap = { offset ->
                        if (cleanView) return@detectTapGestures
                        val current = latestSlot.value
                        if (current.phase != ConnectionPhase.LIVE) latestConfigure.value()
                        else if (expanded && current.activeProtocol != CameraProtocol.USB_PTP &&
                            current.activeProtocol != CameraProtocol.PTP_IP) {
                            val frame = latestBitmap.value
                            if (frame != null && size.width > 0 && size.height > 0) {
                                val scale = if (crop) maxOf(size.width.toFloat()/frame.width, size.height.toFloat()/frame.height)
                                    else minOf(size.width.toFloat()/frame.width, size.height.toFloat()/frame.height)
                                val w = frame.width * scale; val h = frame.height * scale
                                val x = (offset.x - (size.width-w)/2f)/w
                                val y = (offset.y - (size.height-h)/2f)/h
                                if (x in 0f..1f && y in 0f..1f) latestTouchAf.value(x,y)
                            }
                        } else if (!expanded) latestExpand.value()
                    })
                }
        ) {
            val bitmap = decodedFrame
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = slot.label,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = if (crop) ContentScale.Crop else ContentScale.Fit
                )
                if (showEffects) {
                    MonitorGuide(bitmap, options.guide, Modifier.fillMaxSize(), crop = crop)
                    if (options.grid) FloatingThirdsGrid(bitmap, crop, Modifier.fillMaxSize())
                }
            } else if (!cleanView) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(slot.label, color = StudioIvory, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(slot.statusMessage, color = StudioMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onConfigure, border = BorderStroke(1.dp, FocusCyan)) {
                        Text("CONNECT CAMERA", color = FocusCyan, fontSize = 11.sp)
                    }
                }
            }

            if (!cleanView) {
            if (bitmap != null && slot.phase != ConnectionPhase.LIVE) {
                Text(slot.statusMessage, color = StudioIvory, fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.75f)).padding(8.dp))
            }
            if (expanded) {
                FloatingMonitorControls(
                    slot = slot, options = options, onOptionsChanged = onOptionsChanged,
                    minimal = minimalView, fill = fillScreen, keepEffects = keepEffectsInClean,
                    pending = pending, onBack = onExpand, onConfigure = onConfigure,
                    onRecord = onRecord, onToggleClean = onToggleClean,
                    onToggleMinimal = onToggleMinimal, onToggleFill = onToggleFill,
                    onToggleKeepEffects = onToggleKeepEffects, onApplyExposure = onApplyExposure,
                    onToggleSync = onToggleSync, onControls = onControls
                )
            } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .then(if (expanded) Modifier.windowInsetsPadding(WindowInsets.displayCutout) else Modifier)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .align(Alignment.TopCenter),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        text = "${slot.label} • ${slot.telemetry.modelName}",
                        color = StudioIvory,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (slot.telemetry.isRecording) {
                        Spacer(Modifier.width(6.dp))
                        Text("● REC", color = TallyRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("[FULL SCREEN]", color = FocusCyan, fontSize = 10.sp, modifier = Modifier.clickable { onExpand() })
                    Text("[SET]", color = FocusCyan, fontSize = 10.sp, modifier = Modifier.clickable { onControls() })
                    Text(
                        text = if (slot.isSelectedForMasterSync) "[SYNC ON]" else "[SYNC OFF]",
                        color = if (slot.isSelectedForMasterSync) FocusCyan else StudioMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.clickable { onToggleSync() }
                    )
                    Text(
                        text = "[CFG]",
                        color = ChampagneAccent,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.clickable { onConfigure() }
                    )
                }
            }

            if (slot.unexpectedRecStopAlarm) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .background(TallyRed, RoundedCornerShape(6.dp))
                        .clickable { onAckAlarm() }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "⚠ REC STOPPED UNEXPECTEDLY (TAP TO DISMISS)",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp
                    )
                }
            }

            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f))
                .then(if (expanded) Modifier.windowInsetsPadding(WindowInsets.displayCutout) else Modifier)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val t = slot.telemetry
                Text(
                    text = cameraStatusText(slot),
                    modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = StudioIvory,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "${"%.1f".format(t.fps)} FPS",
                    color = FocusCyan,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            } // floating bottom panel
            }
            if (expanded && slot.unexpectedRecStopAlarm) {
                Surface(modifier = Modifier.align(Alignment.Center).clickable { onAckAlarm() },
                    shape = RoundedCornerShape(8.dp), color = TallyRed) {
                    Text("REC STOPPED • TAP TO DISMISS", modifier = Modifier.padding(12.dp),
                        color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            } // visible controls
        }
    }
}

private tailrec fun Context.monitorActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.monitorActivity()
    else -> null
}

@Composable
private fun ImmersiveMonitor(enabled: Boolean) {
    val activity = LocalContext.current.monitorActivity()
    DisposableEffect(activity, enabled) {
        if (!enabled || activity == null) return@DisposableEffect onDispose { }
        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val previousBehavior = controller.systemBarsBehavior
        val previousCutout = if (Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode
        } else {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30)
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (focused) controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        window.decorView.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
        onDispose {
            if (window.decorView.viewTreeObserver.isAlive) {
                window.decorView.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            }
            WindowCompat.setDecorFitsSystemWindows(window, true)
            // Restore only documented behavior constants, rather than an untyped Int.
            // DEFAULT is the normal behavior; the old touch-only mode is deprecated.
            if (previousBehavior == WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE) {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            }
            controller.show(WindowInsetsCompat.Type.systemBars())
            if (Build.VERSION.SDK_INT >= 28) {
                val attrs = window.attributes
                // Explicit assignments satisfy Android Lint's @IntDef check.
                // ALWAYS is only supported from API 30 onward.
                when (previousCutout) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES ->
                        attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER ->
                        attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS -> {
                        if (Build.VERSION.SDK_INT >= 30) {
                            attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                        } else {
                            attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                        }
                    }
                    else -> attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                }
                window.attributes = attrs
            }
        }
    }
}

@Composable
private fun ConnectCameraDialog(
    slot: CameraSlotState,
    onDismiss: () -> Unit,
    onConnect: (String, String, Int, CameraProtocol, String, String) -> Unit,
    onDisconnect: () -> Unit
) {
    var label by remember { mutableStateOf(slot.label) }
    var host by remember { mutableStateOf(slot.host.ifBlank { "192.168.1.2" }) }
    var portStr by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf(CameraProtocol.AUTO) }
    var username by remember { mutableStateOf("admin") }
    var password by remember { mutableStateOf("") }
    val context = LocalContext.current.applicationContext
    var scanRequest by remember { mutableStateOf(0) }
    var scanning by remember { mutableStateOf(false) }
    var discovery by remember { mutableStateOf<DiscoveryResult?>(null) }
    LaunchedEffect(scanRequest) {
        if (scanRequest == 0) return@LaunchedEffect
        scanning = true
        discovery = null
        try { discovery = CameraDiscovery(context).scan() }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { discovery = DiscoveryResult(emptyList(), e.message ?: "Discovery failed") }
        finally { scanning = false }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioSurface,
        title = { Text("Configure ${slot.label}", color = StudioIvory) },
        text = {
            Column(modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("WIRELESS DISCOVERY (DEV)", color = FocusCyan, fontWeight = FontWeight.Bold)
                Text("Camera: Connect to EOS Utility → Add a device. Join its Wi-Fi or the same router, then scan. Close Camera Connect first.", color = StudioMuted, fontSize = 11.sp)
                OutlinedButton(onClick = { scanRequest++ }, enabled = !scanning) {
                    Text(if (scanning) "SCANNING…" else "FIND CAMERAS")
                }
                discovery?.let { result ->
                    Text(result.diagnostics, color = StudioMuted, fontSize = 11.sp)
                    if (result.cameras.isEmpty()) Text("No advertised cameras found. Manual IP remains available; check EOS Utility pairing mode.", color = StudioMuted, fontSize = 11.sp)
                    result.cameras.forEach { camera ->
                        OutlinedButton(onClick = {
                            label = camera.name
                            host = camera.host
                            protocol = CameraProtocol.PTP_IP
                            portStr = camera.port.toString()
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text("${camera.name} • ${camera.host}:${camera.port} (${camera.source})", fontSize = 11.sp)
                        }
                    }
                }
                Text("MANUAL CONNECTION / DEBUG", color = FocusCyan, fontWeight = FontWeight.Bold)
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Camera Label") })
                OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("Camera IP (or 'usb')") })
                if (protocol == CameraProtocol.AUTO) {
                    Text("AUTO: CCAPI 8080 / PTP-IP 15740 / XC 80", color = StudioMuted, fontSize = 11.sp)
                    Text("Select an explicit protocol for a custom port.", color = StudioMuted, fontSize = 11.sp)
                } else if (protocol != CameraProtocol.USB_PTP) {
                    OutlinedTextField(value = portStr, onValueChange = { portStr = it }, label = { Text("TCP port") }, singleLine = true)
                }
                listOf(CameraProtocol.AUTO, CameraProtocol.PTP_IP, CameraProtocol.CCAPI, CameraProtocol.XC_CINEMA, CameraProtocol.USB_PTP).chunked(3).forEach { group ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    group.forEach { p ->
                        FilterChip(
                            selected = protocol == p,
                            onClick = {
                                protocol = p
                                portStr = WifiConnectionPlan.defaultPort(p).takeIf { it > 0 }?.toString().orEmpty()
                            },
                            label = { Text(p.name, fontSize = 10.sp) }
                        )
                    }
                }
                }
                if (protocol == CameraProtocol.PTP_IP) {
                    Text("EOS Utility pairing • Experimental preview/exposure; no remote REC or AF", color = StudioMuted, fontSize = 11.sp)
                }
                if (protocol == CameraProtocol.XC_CINEMA || protocol == CameraProtocol.CCAPI || protocol == CameraProtocol.AUTO) {
                    OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("HTTP Username") })
                    OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("HTTP Password") })
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !scanning && host.isNotBlank() && (protocol == CameraProtocol.AUTO || protocol == CameraProtocol.USB_PTP || portStr.toIntOrNull()?.let { it in 1..65535 } == true),
                onClick = {
                    val port = if (protocol == CameraProtocol.AUTO || protocol == CameraProtocol.USB_PTP) 0 else portStr.toIntOrNull() ?: return@Button
                    onConnect(label, host, port, protocol, username, password)
                },
                colors = ButtonDefaults.buttonColors(containerColor = FocusCyan)
            ) {
                Text("CONNECT", color = StudioObsidian, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row {
                if (slot.phase != ConnectionPhase.DISCONNECTED) {
                    TextButton(onClick = onDisconnect) {
                        Text("DISCONNECT", color = TallyRed)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("CANCEL", color = StudioMuted)
                }
            }
        }
    )
}
