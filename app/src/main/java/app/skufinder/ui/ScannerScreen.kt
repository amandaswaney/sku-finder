package app.skufinder.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Size
import android.view.MotionEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraInfo
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.mlkit.vision.MlKitAnalyzer
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as GSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.skufinder.Banner
import app.skufinder.Box as OBox
import app.skufinder.MatchKind
import app.skufinder.OcrElement
import app.skufinder.OcrLine
import app.skufinder.ScanViewModel
import app.skufinder.SkuMatcher
import app.skufinder.ZoomPresets
import com.google.mlkit.vision.text.Text as MlText
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

private val Mono = FontFamily.Monospace

@Composable
fun ScannerScreen(vm: ScanViewModel, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    if (!granted) {
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("The camera is needed to read carton labels.", textAlign = TextAlign.Center)
            Spacer(Modifier.size(16.dp))
            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
            OutlinedButton(onClick = onClose) { Text("Back") }
        }
        return
    }
    CameraScanner(vm, onClose)
}

private fun Rect.toBox() = OBox(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

private fun MlText.toLines(): List<OcrLine> = textBlocks.flatMap { b ->
    b.lines.map { l ->
        OcrLine(l.text, l.boundingBox?.toBox(), l.elements.map { OcrElement(it.text, it.boundingBox?.toBox()) }, l.confidence)
    }
}

/**
 * Zoom ratio of each lens the back camera lets apps use, relative to the main lens (1.0). Phones that hide their
 * telephoto from other apps simply return fewer lenses, and [ZoomPresets] falls back to 1x / 2x / 4x.
 */
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
private fun lensRatios(ctx: Context, info: CameraInfo): List<Float> = runCatching {
    val mgr = ctx.getSystemService(CameraManager::class.java)
    val id = Camera2CameraInfo.from(info).cameraId
    val logical = mgr.getCameraCharacteristics(id)
    fun equivalents(c: CameraCharacteristics): List<Float> {
        val size = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return emptyList()
        val diag = sqrt(size.width * size.width + size.height * size.height)
        // 35mm-equivalent focal length, so lenses with different sensor sizes compare fairly.
        return c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.map { it * 43.27f / diag } ?: emptyList()
    }
    val main = equivalents(logical).minOrNull() ?: return emptyList()
    val all = equivalents(logical) + logical.physicalCameraIds.flatMap { equivalents(mgr.getCameraCharacteristics(it)) }
    all.map { it / main }.filter { it > 1.05f }.distinct()
}.getOrDefault(emptyList())

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("ClickableViewAccessibility")
@Composable
private fun CameraScanner(vm: ScanViewModel, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val field = LocalField.current
    var torch by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var presets by remember { mutableStateOf(listOf(1f, 2f)) }
    var debug by remember { mutableStateOf(false) }
    var showList by remember { mutableStateOf(false) }
    var focusAt by remember { mutableStateOf<Offset?>(null) }
    var focusState by remember { mutableIntStateOf(0) }
    var focusTick by remember { mutableIntStateOf(0) }

    val previewView = remember {
        PreviewView(ctx).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE // needed for PreviewView.bitmap snapshots
            keepScreenOn = true
            // Remember where a single quick tap lands, to draw the focus ring there. Returning false lets the
            // camera controller handle the tap (focus) and pinches (zoom) as usual.
            setOnTouchListener { _, e ->
                if (e.action == MotionEvent.ACTION_UP && e.pointerCount == 1 && e.eventTime - e.downTime < 300) {
                    focusAt = Offset(e.x, e.y); focusTick++
                }
                false
            }
        }
    }
    val controller = remember {
        LifecycleCameraController(ctx).apply {
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
            // Higher than the 640x480 default so small print is readable from a step back.
            imageAnalysisResolutionSelector = ResolutionSelector.Builder()
                .setResolutionStrategy(ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build()
        }
    }

    DisposableEffect(Unit) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val main = ContextCompat.getMainExecutor(ctx)
        // OCR result handling and matching run off the main thread, so the preview never stutters.
        val worker = Executors.newSingleThreadExecutor()
        val alive = AtomicBoolean(true)
        previewView.controller = controller
        controller.setImageAnalysisAnalyzer(
            worker,
            MlKitAnalyzer(listOf(recognizer), ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED, worker) { result ->
                val lines = result.getValue(recognizer)?.toLines() ?: emptyList()
                val hits = SkuMatcher.findHits(lines, vm.activeSkus)
                main.execute { if (alive.get()) vm.onFrame(lines, hits) { previewView.bitmap } }
            },
        )
        controller.bindToLifecycle(owner)
        controller.initializationFuture.addListener({
            if (!alive.get()) return@addListener
            val info = controller.cameraInfo ?: return@addListener
            val max = info.zoomState.value?.maxZoomRatio ?: 1f
            presets = ZoomPresets.build(lensRatios(ctx, info), max)
            controller.setZoomRatio(vm.settings.zoomRatio.coerceIn(1f, max))
        }, main)
        controller.zoomState.observe(owner) { zoom = it.zoomRatio }
        controller.tapToFocusState.observe(owner) { focusState = it }
        onDispose {
            alive.set(false)
            vm.settings.zoomRatio = zoom
            controller.zoomState.removeObservers(owner)
            controller.tapToFocusState.removeObservers(owner)
            controller.clearImageAnalysisAnalyzer()
            controller.unbind()
            recognizer.close()
            worker.shutdown()
            vm.onScannerClosed()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ previewView }, Modifier.fillMaxSize())
        Overlay(vm, debug)
        FocusRing(focusAt, focusState, focusTick)

        // Top: back + collapsed progress; tap to see the list.
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(onClick = onClose, shape = CircleShape, color = field.overlay, modifier = Modifier.size(48.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = field.onOverlay) }
                }
                Spacer(Modifier.width(8.dp))
                val total = vm.targets.size
                val done = vm.targets.count { it.foundAt != null }
                Surface(onClick = { showList = !showList }, shape = RoundedCornerShape(24.dp), color = field.overlay, modifier = Modifier.weight(1f).height(48.dp)) {
                    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("$done of $total found", color = field.onOverlay, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(if (showList) "Hide" else "Show", color = field.onOverlay.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                        Icon(if (showList) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = field.onOverlay.copy(alpha = 0.7f))
                    }
                }
            }
            if (showList) Surface(Modifier.padding(top = 8.dp).fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = field.overlay) {
                FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    vm.targets.forEach { t ->
                        val isFound = t.foundAt != null
                        Row(
                            Modifier.clip(RoundedCornerShape(8.dp)).background(if (isFound) field.exact.copy(alpha = 0.25f) else field.onOverlay.copy(alpha = 0.08f))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (isFound) { Icon(Icons.Filled.CheckCircle, null, Modifier.size(14.dp), tint = field.onOverlay); Spacer(Modifier.width(4.dp)) }
                            Text(t.sku + if (t.partialCodes.isNotEmpty()) " (${t.partialCodes.size})" else "", fontFamily = Mono, color = field.onOverlay, fontSize = 14.sp)
                        }
                    }
                }
            }
            if (debug) DebugPanel(vm)
        }

        // Bottom: hint, then either the match banner or the controls.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val near = vm.frame.hits.firstOrNull { it.kind == MatchKind.NEAR }
            val msg = near?.let { "Close to ${it.target}. Move closer or steady the phone." } ?: vm.hint
            if (msg != null && vm.banner == null) {
                Surface(shape = RoundedCornerShape(16.dp), color = if (near != null) ScanColors.Near else field.overlay) {
                    Text(
                        msg, Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        color = if (near != null) Color.Black else field.onOverlay, style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Spacer(Modifier.size(10.dp))
            }
            val b = vm.banner
            if (b != null) MatchBanner(vm, b, onClose)
            else {
                // Zoom presets from this phone's lenses. Pinch still works for anything in between.
                Row(Modifier.clip(RoundedCornerShape(24.dp)).background(field.overlay).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    val selected = presets.minByOrNull { abs(it - zoom) }?.takeIf { abs(it - zoom) < 0.15f }
                    presets.forEach { p ->
                        val on = p == selected
                        Surface(
                            onClick = { controller.setZoomRatio(p) }, shape = RoundedCornerShape(20.dp),
                            color = if (on) field.accent else Color.Transparent, modifier = Modifier.height(44.dp).widthIn(min = 54.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(ZoomPresets.label(p), color = if (on) field.onAccent else field.onOverlay, fontWeight = if (on) FontWeight.Bold else FontWeight.SemiBold, fontSize = 14.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(field.overlay).padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ControlButton(if (torch) "Turn light off" else "Turn light on", torch, onClick = { torch = !torch; controller.enableTorch(torch) }) {
                        Icon(if (torch) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff, null)
                    }
                    ControlButton(if (vm.soundOn) "Sound on. Tap for vibrate only" else "Vibrate only. Tap to turn sound on", false, onClick = { vm.toggleSound() }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (vm.soundOn) Icons.AutoMirrored.Filled.VolumeUp else Icons.Filled.Vibration, null)
                        }
                    }
                    ControlButton("Show all text read", debug, onClick = { debug = !debug }) { Icon(Icons.Outlined.TextFields, null) }
                }
            }
        }
    }
}

@Composable
private fun ControlButton(label: String, on: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val field = LocalField.current
    Surface(
        onClick = onClick, shape = RoundedCornerShape(14.dp),
        color = if (on) field.accent else field.onOverlay.copy(alpha = 0.1f),
        contentColor = if (on) field.onAccent else field.onOverlay,
        modifier = Modifier.size(width = 72.dp, height = 56.dp).semantics { contentDescription = label },
    ) { Box(contentAlignment = Alignment.Center) { content() } }
}

/** Non-blocking match card: the camera keeps scanning; it hides itself after 6 seconds. */
@Composable
private fun MatchBanner(vm: ScanViewModel, b: Banner, onClose: () -> Unit) {
    val field = LocalField.current
    val partial = b.hit.kind == MatchKind.PARTIAL
    val color = if (partial) field.partial else field.exact
    LaunchedEffect(b.item.id) { delay(6000); vm.dismissBanner(b) }
    val allFound = vm.targets.none { it.foundAt == null }
    Surface(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.background, border = BorderStroke(2.dp, color),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    b.image?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        if (partial) "PARTIAL MATCH" else "FOUND", fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
                        color = if (partial) field.partialText else if (field.dark) field.exact else Color(0xFF13773D),
                    )
                    Text(if (partial) b.hit.seenText else b.hit.target, fontFamily = Mono, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(
                        listOfNotNull(if (partial) "Contains \"${b.hit.target}\"" else null, b.hit.qty?.let { "Qty $it" } ?: "Qty not read").joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.rejectBanner(b) }, Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(12.dp)) { Text("Not it") }
                Button(
                    onClick = { vm.dismissBanner(b); if (allFound) onClose() },
                    modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = field.accent, contentColor = field.onAccent),
                ) { Text(if (allFound) "All found" else "Got it", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/** Shows where you tapped to focus: white while focusing, green once it locks, then fades out. */
@Composable
private fun FocusRing(at: Offset?, state: Int, tick: Int) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(tick) { if (at != null) { visible = true; delay(1500); visible = false } }
    AnimatedVisibility(visible && at != null, enter = fadeIn(), exit = fadeOut()) {
        val ringColor = when (state) {
            CameraController.TAP_TO_FOCUS_FOCUSED -> Color(0xFF2BD576)
            CameraController.TAP_TO_FOCUS_NOT_FOCUSED, CameraController.TAP_TO_FOCUS_FAILED -> Color(0xFFFFB300)
            else -> Color.White
        }
        val r = with(LocalDensity.current) { 32.dp.toPx() }
        Canvas(Modifier.fillMaxSize()) {
            at?.let { drawCircle(ringColor, r, it, style = Stroke(width = 4.dp.toPx())) }
        }
    }
}

@Composable
private fun DebugPanel(vm: ScanViewModel) {
    Surface(
        Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(max = 180.dp),
        shape = RoundedCornerShape(16.dp), color = Color.Black.copy(alpha = 0.7f),
    ) {
        val lines = vm.frame.lines
        Text(
            if (lines.isEmpty()) "No text read" else lines.joinToString("\n") { it.text },
            Modifier.verticalScroll(rememberScrollState()).padding(12.dp),
            color = Color.White, fontFamily = Mono, style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun Overlay(vm: ScanViewModel, debug: Boolean) {
    val frame = vm.frame
    val field = LocalField.current
    val density = LocalDensity.current
    // Sized in sp so labels look the same on every screen density.
    val textPx = with(density) { 14.sp.toPx() }
    val labelPaint = remember(textPx) {
        Paint().apply { isAntiAlias = true; textSize = textPx; isFakeBoldText = true; typeface = android.graphics.Typeface.MONOSPACE }
    }
    Canvas(Modifier.fillMaxSize()) {
        if (debug) frame.lines.forEach { l -> l.box?.let { drawBox(it, ScanColors.Debug, 2f, dashed = false) } }
        val padPx = 6.dp.toPx()
        val labelH = textPx + 2 * padPx
        frame.hits.forEach { h ->
            val b = h.box ?: return@forEach
            val color = when (h.kind) {
                MatchKind.EXACT -> field.exact
                MatchKind.PARTIAL -> field.partial
                MatchKind.NEAR -> ScanColors.Near
            }
            drawBox(b, color, if (h.kind == MatchKind.NEAR) 3.dp.toPx() else 4.dp.toPx(), dashed = h.kind == MatchKind.NEAR)
            val qty = h.qty?.let { " · $it" } ?: ""
            val label = when (h.kind) {
                MatchKind.EXACT -> h.target + qty
                MatchKind.PARTIAL -> "Partial: ${h.seenText}$qty"
                MatchKind.NEAR -> "Possible: ${h.target}"
            }
            labelPaint.color = Color(0xFF0E1116).toArgb()
            val w = labelPaint.measureText(label)
            val top = (b.top - labelH - 8.dp.toPx()).coerceAtLeast(0f)
            drawRoundRect(color, Offset(b.left - padPx, top), GSize(w + 2 * padPx, labelH), CornerRadius(6.dp.toPx()))
            drawContext.canvas.nativeCanvas.drawText(label, b.left, top + padPx + textPx * 0.85f, labelPaint)
        }
    }
}

private fun DrawScope.drawBox(b: OBox, color: Color, width: Float, dashed: Boolean) {
    val pad = 10f
    drawRoundRect(
        color = color,
        topLeft = Offset(b.left - pad, b.top - pad),
        size = GSize(b.right - b.left + 2 * pad, b.bottom - b.top + 2 * pad),
        cornerRadius = CornerRadius(12f, 12f),
        style = Stroke(width, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(24f, 14f)) else null),
    )
}
