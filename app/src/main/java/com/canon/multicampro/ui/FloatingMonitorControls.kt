package com.canon.multicampro.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.canon.multicampro.domain.model.CameraProtocol
import com.canon.multicampro.domain.model.CameraSlotState
import com.canon.multicampro.domain.model.ConnectionPhase
import com.canon.multicampro.ui.theme.FocusCyan
import com.canon.multicampro.ui.theme.TallyRed

// The parent tile owns decoding, immersive mode, touch AF and clean-view state.
// This composable only places controls over the existing preview.
@Composable
internal fun FloatingMonitorControls(
    slot: CameraSlotState, options: MonitorOptions,
    onOptionsChanged: (MonitorOptions) -> Unit,
    minimal: Boolean, fill: Boolean, keepEffects: Boolean, pending: Boolean,
    onBack: () -> Unit, onConfigure: () -> Unit, onRecord: () -> Unit,
    onToggleClean: () -> Unit, onToggleMinimal: () -> Unit, onToggleFill: () -> Unit,
    onToggleKeepEffects: () -> Unit, onApplyExposure: (String, String) -> Unit,
    onToggleSync: () -> Unit, onControls: () -> Unit
) {
    val t = slot.telemetry
    val live = slot.phase == ConnectionPhase.LIVE
    val canRecord = live && !pending && slot.activeProtocol != CameraProtocol.PTP_IP
    var exposureOpen by rememberSaveable(slot.slotIndex) { mutableStateOf(false) }
    var exposureKey by rememberSaveable(slot.slotIndex) { mutableStateOf<String?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(6.dp)) {
        val compact = maxHeight < 280.dp
        val railWidth = 64.dp
        // Capture BoxWithConstraintsScope width before entering nested layout scopes.
        val availableControlsWidth = (maxWidth - railWidth - 4.dp).coerceAtLeast(48.dp)
        // Status capsules: no full-width background over the image.
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(end = railWidth),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            FloatingChip("‹ MULTICAM", onClick = onBack)
            Surface(shape = RoundedCornerShape(12.dp), color = Color.Black.copy(alpha = .62f), modifier = Modifier.weight(1f, fill = false)) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(slot.label, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false), fontSize = 11.sp)
                    if (t.isRecording) Text("● REC", color = TallyRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    if (live) Text(if (slot.activeProtocol == CameraProtocol.USB_PTP) "USB" else "WI-FI", color = FocusCyan, fontSize = 10.sp)
                    Text(cameraStatusText(slot), color = Color.White, fontSize = 10.sp, maxLines = 1)
                    Text("${"%.1f".format(t.fps)} FPS", color = FocusCyan, fontSize = 10.sp, maxLines = 1)
                }
            }
        }
        // Right rail stays above preview. REC uses the existing command callback.
        Column(Modifier.align(Alignment.CenterEnd).width(railWidth), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 5.dp)) {
            RecordControl(t.isRecording, canRecord, pending, onRecord)
            FloatingChip("CLEAN", onClick = onToggleClean)
            FloatingChip(if (minimal) "FULL" else "MIN", active = minimal, onClick = onToggleMinimal)
            if (!minimal) FloatingChip(if (fill) "FILL" else "FIT", active = fill, onClick = onToggleFill)
        }
        if (!minimal) {
            if (exposureKey == null) Column(Modifier.align(Alignment.CenterStart),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FloatingChip(if (exposureOpen) "− EXP" else "+ EXP", active = exposureOpen) {
                    exposureOpen = !exposureOpen
                    if (!exposureOpen) exposureKey = null
                }
                if (exposureOpen) {
                    // On shorter displays use a horizontal strip, to avoid a tall stack.
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.widthIn(max = availableControlsWidth).horizontalScroll(rememberScrollState())) {
                        listOf("iso" to "ISO ${t.iso}", "tv" to t.shutterSpeed, "av" to t.aperture, "wb" to "WB ${t.whiteBalance}").forEach { (key, label) ->
                            FloatingChip(label, active = exposureKey == key, enabled = live) { exposureKey = if (exposureKey == key) null else key }
                        }
                    }
                }
            }
            exposureKey?.takeIf { exposureOpen }?.let { key ->
                // Non-modal, positioned near the top rather than replacing the preview.
                ExposureQuickPanel(slot, key, pending, onApplyExposure, { exposureKey = null },
                    Modifier.align(Alignment.CenterStart).widthIn(max = availableControlsWidth))
            }
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(end = railWidth)) {
                MonitorToolbar(options, onOptionsChanged, floating = true) {
                    FloatingChip(if (keepEffects) "CLEAN: FX" else "CLEAN: RAW", active = keepEffects, onClick = onToggleKeepEffects)
                    FloatingChip(if (slot.isSelectedForMasterSync) "SYNC ON" else "SYNC OFF", active = slot.isSelectedForMasterSync, onClick = onToggleSync)
                    FloatingChip("CFG", onClick = onConfigure)
                    FloatingChip("ADV", onClick = onControls)
                }
            }
        }
    }
}

@Composable
internal fun FloatingChip(label: String, active: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(14.dp),
        color = if (active) Color(0xCC102F36) else Color.Black.copy(alpha = .66f),
        border = BorderStroke(1.dp, if (active) FocusCyan else Color.White.copy(alpha = .28f)),
        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)) {
        Box(Modifier.padding(horizontal = 9.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
            Text(label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                color = if (!enabled) Color.Gray else if (active) FocusCyan else Color.White, maxLines = 1)
        }
    }
}

@Composable
private fun RecordControl(recording: Boolean, enabled: Boolean, pending: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = CircleShape,
        color = Color.Black.copy(alpha = .72f), border = BorderStroke(2.dp, if (enabled) Color.White else Color.Gray),
        modifier = Modifier.size(56.dp).semantics { contentDescription = if (recording) "Stop recording" else "Start recording" }) {
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.size(if (recording) 24.dp else 36.dp)
                .background(if (enabled || recording) TallyRed else TallyRed.copy(alpha = .35f),
                    if (recording) RoundedCornerShape(4.dp) else CircleShape))
            if (pending) CircularProgressIndicator(Modifier.size(48.dp), color = Color.White, strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun ExposureQuickPanel(slot: CameraSlotState, key: String, pending: Boolean,
    onApply: (String, String) -> Unit, dismiss: () -> Unit, modifier: Modifier = Modifier) {
    val t = slot.telemetry
    val current = when (key) { "iso" -> t.iso; "tv" -> t.shutterSpeed; "av" -> t.aperture; else -> t.whiteBalance }
    val ptp = slot.activeProtocol == CameraProtocol.USB_PTP || slot.activeProtocol == CameraProtocol.PTP_IP
    val presets = remember(key) { exposurePresets(key) }
    var chosen by rememberSaveable(slot.slotIndex, key) { mutableStateOf("") }
    val pos = presets.indexOf(chosen.ifBlank { current })
    val live = slot.phase == ConnectionPhase.LIVE
    Surface(modifier = modifier, shape = RoundedCornerShape(14.dp), color = Color.Black.copy(alpha = .9f), border = BorderStroke(1.dp, FocusCyan)) {
        Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("${key.uppercase()} • CAMERA: $current", color = FocusCyan, fontSize = 11.sp)
            if (ptp) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    FloatingChip("−", enabled = !pending && pos > 0) { chosen = presets[pos - 1] }
                    Text(chosen.ifBlank { current }, color = Color.White, fontSize = 15.sp)
                    FloatingChip("+", enabled = !pending && pos < presets.lastIndex) { chosen = presets[(pos + 1).coerceAtLeast(0)] }
                    FloatingChip("APPLY", enabled = live && !pending && chosen.isNotBlank()) { onApply(key, chosen) }
                    FloatingChip("×", onClick = dismiss)
                }
                Row(Modifier.widthIn(max = 300.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    presets.forEach { value -> FloatingChip(value, value == chosen.ifBlank { current }, !pending) { chosen = value } }
                }
            } else {
                // API-specific exposure values differ; preserve exact manual entry.
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    OutlinedTextField(chosen, { chosen = it }, Modifier.width(130.dp), singleLine = true, enabled = !pending, label = { Text("API value") })
                    FloatingChip("APPLY", enabled = live && !pending && chosen.isNotBlank()) { onApply(key, chosen) }
                    FloatingChip("×", onClick = dismiss)
                }
            }
        }
    }
}

@Composable
internal fun FloatingThirdsGrid(bitmap: ImageBitmap, crop: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val scale = if (crop) maxOf(size.width / bitmap.width, size.height / bitmap.height)
            else minOf(size.width / bitmap.width, size.height / bitmap.height)
        val w = bitmap.width * scale; val h = bitmap.height * scale
        val left = (size.width - w) / 2; val top = (size.height - h) / 2
        for (i in 1..2) {
            val x = left + w * i / 3; val y = top + h * i / 3
            drawLine(Color.White.copy(alpha = .6f), Offset(x, top), Offset(x, top + h), 1.dp.toPx())
            drawLine(Color.White.copy(alpha = .6f), Offset(left, y), Offset(left + w, y), 1.dp.toPx())
        }
    }
}
