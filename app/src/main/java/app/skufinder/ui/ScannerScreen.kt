package app.skufinder.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Rect
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.mlkit.vision.MlKitAnalyzer
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.skufinder.Box as OBox
import app.skufinder.MatchKind
import app.skufinder.OcrElement
import app.skufinder.OcrLine
import app.skufinder.ScanViewModel
import com.google.mlkit.vision.text.Text as MlText
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.launch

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
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(32.dp),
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

@Composable
private fun CameraScanner(vm: ScanViewModel, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var torch by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(0f) }
    var debug by remember { mutableStateOf(false) }

    val previewView = remember {
        PreviewView(ctx).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE // needed for PreviewView.bitmap snapshots
            keepScreenOn = true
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
        previewView.controller = controller
        controller.setImageAnalysisAnalyzer(
            main,
            MlKitAnalyzer(listOf(recognizer), ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED, main) { result ->
                val text = result.getValue(recognizer) ?: return@MlKitAnalyzer
                vm.onFrame(text.toLines()) { previewView.bitmap }
            },
        )
        controller.bindToLifecycle(owner)
        controller.zoomState.observe(owner) { zoom = it.linearZoom }
        onDispose {
            controller.zoomState.removeObservers(owner)
            controller.clearImageAnalysisAnalyzer()
            controller.unbind()
            recognizer.close()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ previewView }, Modifier.fillMaxSize())
        Overlay(vm, debug)

        // Top bar: back, progress, remaining SKUs.
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp)) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)) {
                Row(Modifier.padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    val total = vm.targets.size
                    val done = vm.targets.count { it.foundAt != null }
                    Text("$done of $total found", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.width(8.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        vm.targets.forEach { t ->
                            val isFound = t.foundAt != null
                            AssistChip(
                                onClick = {},
                                label = { Text(t.sku, fontFamily = FontFamily.Monospace) },
                                leadingIcon = if (isFound) ({ Icon(Icons.Filled.CheckCircle, null, Modifier.size(16.dp)) }) else null,
                                colors = if (isFound) AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                                else AssistChipDefaults.assistChipColors(),
                            )
                        }
                    }
                }
            }
            if (debug) DebugPanel(vm)
        }

        // Bottom: hint + controls.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val near = vm.frame.hits.firstOrNull { it.kind == MatchKind.NEAR }
            val msg = near?.let { "Close to ${it.target}. Move closer or steady the phone." } ?: vm.hint
            if (msg != null) {
                Surface(shape = RoundedCornerShape(16.dp), color = if (near != null) ScanColors.Near else MaterialTheme.colorScheme.inverseSurface) {
                    Text(
                        msg, Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        color = if (near != null) Color.Black else MaterialTheme.colorScheme.inverseOnSurface,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Spacer(Modifier.size(8.dp))
            }
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)) {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledIconToggleButton(checked = torch, onCheckedChange = { torch = it; controller.enableTorch(it) }) {
                        Icon(if (torch) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff, "Flashlight")
                    }
                    Icon(Icons.Filled.ZoomIn, null, Modifier.padding(start = 8.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(value = zoom, onValueChange = { zoom = it; controller.setLinearZoom(it) }, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                    FilledIconToggleButton(checked = debug, onCheckedChange = { debug = it }) {
                        Icon(Icons.Outlined.TextFields, "Show all text read")
                    }
                }
            }
        }
    }

    vm.alert?.let { a ->
        val scope = rememberCoroutineScope()
        val remaining = vm.targets.count { it.foundAt == null }
        Dialog(onDismissRequest = { vm.dismissAlert() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.padding(16.dp), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.padding(20.dp)) {
                    val partial = a.hit.kind == MatchKind.PARTIAL
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CheckCircle, null, tint = if (partial) ScanColors.Partial else ScanColors.Match, modifier = Modifier.size(32.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(if (partial) "Partial match" else "Found", style = MaterialTheme.typography.headlineSmall)
                    }
                    Spacer(Modifier.size(8.dp))
                    if (partial) {
                        // Lead with the code on the box: that's what the user needs to check.
                        Text(a.hit.seenText, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Text("Contains \"${a.hit.target}\", which you searched for. Check it's the right item.", style = MaterialTheme.typography.bodyMedium)
                        Text(a.hit.qty?.let { "Qty $it" } ?: "Qty not read", style = MaterialTheme.typography.titleMedium)
                    } else {
                        Text(a.hit.target, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Text(a.hit.qty?.let { "Qty $it" } ?: "Qty not read", style = MaterialTheme.typography.titleMedium)
                        Text("Read as \"${a.hit.seenText}\"", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    a.image?.let {
                        Spacer(Modifier.size(12.dp))
                        Image(
                            it.asImageBitmap(), "Snapshot",
                            Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(RoundedCornerShape(16.dp)),
                            contentScale = ContentScale.Crop,
                        )
                    }
                    Spacer(Modifier.size(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        if (a.image != null) OutlinedButton(onClick = {
                            scope.launch {
                                // The snapshot file is written in the background; give it a moment.
                                var ok = false
                                repeat(10) { if (!ok) { ok = vm.saveToPhotos(a.item); if (!ok) kotlinx.coroutines.delay(200) } }
                                Toast.makeText(ctx, if (ok) "Saved to Photos" else "Couldn't save the photo", Toast.LENGTH_SHORT).show()
                            }
                        }) { Text("Save photo") }
                        if (remaining == 0) Button(onClick = { vm.dismissAlert(); onClose() }) { Text("All found") }
                        else Button(onClick = { vm.dismissAlert() }) { Text("Keep scanning") }
                    }
                }
            }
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
            color = Color.White, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun Overlay(vm: ScanViewModel, debug: Boolean) {
    val frame = vm.frame
    val labelPaint = remember {
        Paint().apply { isAntiAlias = true; textSize = 40f; isFakeBoldText = true }
    }
    Canvas(Modifier.fillMaxSize()) {
        if (debug) frame.lines.forEach { l ->
            l.box?.let { drawBox(it, ScanColors.Debug, 2f, dashed = false) }
        }
        frame.hits.forEach { h ->
            val b = h.box ?: return@forEach
            val color = when (h.kind) {
                MatchKind.EXACT -> ScanColors.Match
                MatchKind.PARTIAL -> ScanColors.Partial
                MatchKind.NEAR -> ScanColors.Near
            }
            drawBox(b, color, if (h.kind == MatchKind.NEAR) 6f else 10f, dashed = h.kind == MatchKind.NEAR)
            val qty = h.qty?.let { "  ·  $it" } ?: ""
            val label = when (h.kind) {
                MatchKind.EXACT -> h.target + qty
                MatchKind.PARTIAL -> "Partial: ${h.seenText}$qty"
                MatchKind.NEAR -> "Possible: ${h.target}"
            }
            labelPaint.color = Color.Black.toArgb()
            val w = labelPaint.measureText(label)
            val top = (b.top - 70f).coerceAtLeast(0f)
            drawRoundRect(color, Offset(b.left - 12f, top), GSize(w + 28f, 56f), CornerRadius(14f, 14f))
            drawContext.canvas.nativeCanvas.drawText(label, b.left + 2f, top + 41f, labelPaint)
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
