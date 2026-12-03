package com.canon.multicampro.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.canon.multicampro.domain.model.CameraSlotState
import com.canon.multicampro.domain.model.CameraProtocol
import com.canon.multicampro.domain.model.ConnectionPhase
import java.util.Locale

internal fun decodeMonitorFrame(bytes: ByteArray, options: MonitorOptions): ImageBitmap? {
    val effects = options.lut != null || options.falseColor || options.zebra > 0
    val bitmap = BitmapFactory.decodeByteArray(bytes,0,bytes.size) ?: return null
    if (!effects) return bitmap.asImageBitmap()
    // Keep analysis off the transport thread and bound pixel work in effect mode.
    val scale = (640f / maxOf(bitmap.width,bitmap.height)).coerceAtMost(1f)
    val image = if (scale < 1) Bitmap.createScaledBitmap(bitmap,(bitmap.width*scale).toInt().coerceAtLeast(1),(bitmap.height*scale).toInt().coerceAtLeast(1),true) else bitmap
    val w = image.width; val h = image.height; val pixels = IntArray(w*h)
    image.getPixels(pixels,0,w,0,0,w,h)
    for (y in 0 until h) for (x in 0 until w) { val i=y*w+x; pixels[i]=MonitorMath.transform(pixels[i],x,y,options) }
    val result = Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888)
    if (image !== bitmap) image.recycle()
    bitmap.recycle()
    return result.asImageBitmap()
}
@Composable
internal fun MonitorGuide(bitmap: ImageBitmap, guide: FrameGuide, modifier: Modifier = Modifier, crop: Boolean = false) {
    val ratio = guide.ratio ?: return
    Canvas(modifier) {
        val scale = if (crop) maxOf(size.width / bitmap.width, size.height / bitmap.height)
            else minOf(size.width / bitmap.width, size.height / bitmap.height)
        val w = bitmap.width * scale; val h = bitmap.height * scale
        val (gw,gh) = MonitorMath.guideSize(w,h,ratio)
        val left=(size.width-gw)/2; val top=(size.height-gh)/2
        val right=left+gw; val bottom=top+gh
        val shade=Color.Black.copy(alpha=.40f)
        drawRect(shade,Offset((size.width-w)/2,(size.height-h)/2),Size(w,(h-gh)/2))
        drawRect(shade,Offset((size.width-w)/2,bottom),Size(w,(h-gh)/2))
        drawRect(shade,Offset((size.width-w)/2,top),Size((w-gw)/2,gh))
        drawRect(shade,Offset(right,top),Size((w-gw)/2,gh))
        drawRect(Color.White,Offset(left,top),Size(gw,gh),style=Stroke(1.5.dp.toPx()))
    }
}
@Composable
internal fun MonitorToolbar(options: MonitorOptions, change: (MonitorOptions)->Unit, floating: Boolean = false, extraContent: @Composable RowScope.() -> Unit = {}) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(options)
    val update by rememberUpdatedState(change)
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri != null) scope.launch {
            loading=true
            try {
                val lut=withContext(Dispatchers.IO) {
                    val stream=context.contentResolver.openInputStream(uri) ?: kotlin.error("Cannot open LUT")
                    val text=stream.bufferedReader().use { reader ->
                        val result=StringBuilder(); val chars=CharArray(8192)
                        while(true) { val n=reader.read(chars); if(n<0) break; require(result.length+n<=4_000_000) { "LUT too large" }; result.append(chars,0,n) }; result.toString()
                    }
                    CubeLut.parse(text)
                }
                update(latest.copy(lut=lut,lutName="CUSTOM",falseColor=false))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch(e: Exception) { error=e.message ?: "Invalid LUT" }
            finally { loading=false }
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        if (floating) {
            FloatingChip(if(loading) "LOADING" else "LUT ${options.lutName}", options.lut != null, enabled = !loading) {
                if(options.lut!=null) change(options.copy(lut=null,lutName="OFF")) else picker.launch(arrayOf("*/*"))
            }
            FloatingChip("FALSE COLOR", options.falseColor) { change(options.copy(falseColor=!options.falseColor)) }
            FloatingChip("ZEBRA ${if(options.zebra==0) "OFF" else options.zebra.toString()+"%"}", options.zebra>0) {
                change(options.copy(zebra=when(options.zebra){0->70;70->95;95->100;else->0}))
            }
            FloatingChip("FRAME ${options.guide.label}", options.guide!=FrameGuide.OFF) {
                change(options.copy(guide=FrameGuide.values()[(options.guide.ordinal+1)%FrameGuide.values().size]))
            }
            FloatingChip("GRID", options.grid) { change(options.copy(grid=!options.grid)) }
            extraContent()
        } else {
            FilterChip(selected=options.lut!=null,onClick={ if(options.lut!=null) change(options.copy(lut=null,lutName="OFF")) else picker.launch(arrayOf("*/*")) },enabled=!loading,label={Text(if(loading) "LOADING" else "LUT ${options.lutName}",fontSize=11.sp)})
            FilterChip(selected=options.falseColor,onClick={change(options.copy(falseColor=!options.falseColor))},label={Text("FALSE COLOR",fontSize=11.sp)})
            FilterChip(selected=options.zebra>0,onClick={change(options.copy(zebra=when(options.zebra){0->70;70->95;95->100;else->0}))},label={Text("ZEBRA ${if(options.zebra==0) "OFF" else options.zebra.toString()+"%"}",fontSize=11.sp)})
            FilterChip(selected=options.guide!=FrameGuide.OFF,onClick={change(options.copy(guide=FrameGuide.values()[(options.guide.ordinal+1)%FrameGuide.values().size]))},label={Text("FRAME ${options.guide.label}",fontSize=11.sp)})
        }
    }
    if(options.falseColor && !floating) Text("Preview luma: purple/blue low • green/pink mid • yellow/red high",fontSize=10.sp,color=Color.White)
    error?.let { msg -> AlertDialog(onDismissRequest={error=null},title={Text("LUT")},text={Text(msg)},confirmButton={TextButton(onClick={error=null}){Text("OK")}}) }
}
// Presets match values already supported by the EOS PTP encoder. Actual camera/lens
// availability depends on shooting mode; the camera may reject a preset.
internal fun exposurePresets(key: String): List<String> = when(key) {
    "iso" -> listOf("Auto","100","125","160","200","250","320","400","500","640","800","1000","1250","1600","2000","2500","3200","4000","5000","6400","8000","10000","12800","16000","20000","25600","51200","102400")
    "tv" -> listOf("1/25","1/30","1/40","1/50","1/60","1/80","1/100","1/125","1/160","1/200","1/250","1/320","1/400","1/500","1/640","1/800","1/1000","1/2000","1/4000","1/8000")
    "av" -> listOf("f/1.4","f/1.6","f/1.8","f/2","f/2.2","f/2.5","f/2.8","f/3.2","f/3.5","f/4","f/4.5","f/5","f/5.6","f/6.3","f/7.1","f/8","f/9","f/10","f/11","f/13","f/14","f/16","f/22")
    else -> (2500..10000 step 100).map { "${it}K" }
}
@Composable
internal fun IndividualCameraControls(slot: CameraSlotState, vm: MultiCamViewModel, initialKey: String = "iso", dismiss: ()->Unit) {
    var key by remember(slot.slotIndex, initialKey) { mutableStateOf(initialKey) }
    var value by remember(slot.slotIndex, key) { mutableStateOf("") }
    val live = slot.phase == ConnectionPhase.LIVE
    val ptp = slot.activeProtocol == CameraProtocol.USB_PTP || slot.activeProtocol == CameraProtocol.PTP_IP
    val t = slot.telemetry
    val current = when(key) { "iso" -> t.iso; "tv" -> t.shutterSpeed; "av" -> t.aperture; else -> t.whiteBalance }
    val busy by vm.pendingSlots.collectAsState()
    val pending = slot.slotIndex in busy
    val presets = remember(key) { exposurePresets(key) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("${slot.label} • Camera controls") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(cameraStatusText(slot))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(enabled = live && !pending && slot.activeProtocol != CameraProtocol.PTP_IP, onClick = { vm.setIndividualRecord(slot.slotIndex, !t.isRecording) }) { Text(if(t.isRecording) "STOP REC" else "REC") }
                OutlinedButton(enabled = live && ptp && !pending, onClick = { vm.refreshCameraStatus(slot.slotIndex) }) { Text("REFRESH") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("iso" to "ISO", "tv" to "SHUTTER", "av" to "APERTURE", "wb" to "WB / K").forEach { (k,label) ->
                    FilterChip(selected = key == k, onClick = { key = k }, label = { Text(label) })
                }
            }
            Text("Camera reports: $current", color = com.canon.multicampro.ui.theme.FocusCyan)
            if(ptp) {
                // Scrollable value wheel/list; use manual entry for exact values or advanced hex.
                val position = presets.indexOf(value.ifBlank { current }).let { if(it < 0) (if(key == "wb") presets.indexOf("5600K") else 0).coerceAtLeast(0) else it }
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !pending && position > 0, onClick = { value = presets[position-1] }) { Text("−") }
                    Text(value.ifBlank { current }, modifier = Modifier.weight(1f), fontSize = 18.sp)
                    OutlinedButton(enabled = !pending && position < presets.lastIndex, onClick = { value = presets[position+1] }) { Text("+") }
                }
                // Full list is accessible by horizontal scrolling. Selecting does not send a command until APPLY.
                val scroll = rememberScrollState()
                Row(Modifier.horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    presets.forEach { p -> FilterChip(selected = p == value.ifBlank { current }, enabled = !pending, onClick = { value = p }, label = { Text(p) }) }
                }
            }
            OutlinedTextField(value = value, onValueChange = { value = it }, enabled = !pending, singleLine = true,
                label = { Text(if(ptp) "Selected value / manual input" else "Camera API value") })
            Text(if(ptp) "Use M mode. WB changes to Kelvin. Lens, frame rate or camera mode may limit available values." else "Enter the exact value accepted by this camera API.", fontSize = 11.sp)
            if(slot.activeProtocol == CameraProtocol.PTP_IP) Text("Wi-Fi exposure is experimental; recording/AF unavailable.", fontSize = 11.sp)
            Button(enabled = live && !pending && value.isNotBlank(), onClick = { vm.setIndividualExposure(slot.slotIndex, key, value) }) { Text(if(pending) "SENDING…" else "APPLY TO CAMERA") }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("CLOSE") } })
}
internal fun cameraStatusText(slot: CameraSlotState): String {
    if(slot.phase!=ConnectionPhase.LIVE) return "BAT — | FREE —"
    val t=slot.telemetry
    val battery=t.batteryLevel.takeUnless { it=="OK" || it.isBlank() } ?: "—"
    val free=t.storageFreeBytes?.let { String.format(Locale.ROOT,"%.1f GB",it/1_000_000_000.0) } ?: "—"
    return "BAT $battery | FREE $free"
}
