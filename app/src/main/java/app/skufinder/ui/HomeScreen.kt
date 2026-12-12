package app.skufinder.ui

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.skufinder.FoundItem
import app.skufinder.ScanViewModel
import app.skufinder.Target
import app.skufinder.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private val Mono = FontFamily.Monospace

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(vm: ScanViewModel, onScan: () -> Unit) {
    val field = LocalField.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var input by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var warning by remember { mutableStateOf<String?>(null) }
    var viewing by remember { mutableStateOf<FoundItem?>(null) }
    val active = vm.targets.filter { it.foundAt == null }
    val ticked = vm.targets.filter { it.foundAt != null }

    fun hideKeyboard() { focus.clearFocus(); keyboard?.hide() }
    fun add() {
        val r = vm.addTargets(input)
        error = r.error; warning = r.warning
        if (r.error == null) input = ""
    }
    fun undoable(message: String, undo: () -> Unit) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            if (snackbar.showSnackbar(message, "Undo", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) undo()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (active.isNotEmpty()) Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                Button(
                    onClick = { hideKeyboard(); onScan() },
                    modifier = Modifier.fillMaxWidth().height(64.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = field.accent, contentColor = field.onAccent),
                ) {
                    Icon(Icons.Filled.DocumentScanner, null)
                    Spacer(Modifier.width(10.dp))
                    Text("Scan for ${active.size} SKU" + if (active.size > 1) "s" else "", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
            }
        },
    ) { pad ->
        Box(
            Modifier.fillMaxSize()
                // Tapping any empty space closes the keyboard.
                .pointerInput(Unit) { detectTapGestures { hideKeyboard() } },
        ) {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 0.dp, bottom = pad.calculateBottomPadding() + 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { Header(vm) }
                item { UpdateBanner(vm) }
                item {
                    Text("Add SKU or part of one", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.Top) {
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it; error = null; warning = null },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("e.g. INK-30-BU or INK", fontFamily = Mono) },
                            singleLine = true,
                            isError = error != null,
                            textStyle = TextStyle(fontFamily = Mono, fontSize = 18.sp),
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = if (field.dark) field.accent else MaterialTheme.colorScheme.onSurface,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            ),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { add() }),
                        )
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            onClick = { add() }, enabled = input.isNotBlank(),
                            shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.padding(top = 4.dp).size(56.dp),
                        ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Add, "Add SKU") } }
                    }
                    val note = error ?: warning ?: "Commas for several. Dashes, spaces and case don't matter."
                    Text(
                        note, Modifier.padding(top = 4.dp, start = 4.dp), style = MaterialTheme.typography.bodySmall,
                        color = when { error != null -> MaterialTheme.colorScheme.error; warning != null -> field.partialText; else -> MaterialTheme.colorScheme.onSurfaceVariant },
                    )
                }
                if (vm.targets.isNotEmpty()) item {
                    SectionTitle("Looking for · ${active.size}") {
                        TextButton(onClick = { val undo = vm.clearAll(); undoable("List cleared", undo) }) { Text("Clear") }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        active.forEach { t -> ActiveChip(t) { val undo = vm.removeTarget(t); undoable("Removed ${t.sku}", undo) } }
                        ticked.forEach { t -> TickedChip(t) { vm.searchAgain(t) } }
                    }
                    if (ticked.isNotEmpty()) Text(
                        "Tap a ticked SKU to look for it again.", Modifier.padding(top = 6.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (vm.targets.isEmpty() && vm.found.isEmpty()) item { EmptyState() }
                if (vm.found.isNotEmpty()) {
                    item {
                        SectionTitle("Found · ${vm.found.size}") {
                            TextButton(onClick = { val undo = vm.clearFound(); undoable("Found list cleared", undo) }) { Text("Clear") }
                        }
                    }
                    items(vm.found, key = { it.id }) { f -> FoundRow(vm, f) { viewing = f } }
                }
            }
        }
    }
    viewing?.let { SnapshotDialog(vm, it) { viewing = null } }
}

@Composable
private fun Header(vm: ScanViewModel) {
    val field = LocalField.current
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("SKU Finder", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        RoundIconButton(onClick = { vm.toggleTheme(field.dark) }, label = if (field.dark) "Switch to light mode" else "Switch to dark mode") {
            Icon(if (field.dark) Icons.Filled.LightMode else Icons.Filled.DarkMode, null)
        }
        Spacer(Modifier.width(8.dp))
        val available = vm.update is UpdateState.Available
        RoundIconButton(onClick = { vm.checkForUpdate(manual = true) }, label = if (available) "Update available" else "Check for updates") {
            Box {
                if (vm.update is UpdateState.Checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(Icons.Filled.Download, null)
                if (available) Box(Modifier.align(Alignment.TopEnd).size(9.dp).clip(CircleShape).background(field.accent))
            }
        }
    }
}

@Composable
private fun RoundIconButton(onClick: () -> Unit, label: String, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.size(44.dp).semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun UpdateBanner(vm: ScanViewModel) {
    val field = LocalField.current
    val ctx = LocalContext.current
    when (val u = vm.update) {
        is UpdateState.Available, is UpdateState.Downloading -> {
            val release = if (u is UpdateState.Available) u.release else (u as UpdateState.Downloading).release
            Surface(shape = RoundedCornerShape(14.dp), color = field.banner, border = BorderStroke(1.dp, field.bannerBorder)) {
                Column(Modifier.padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Version ${release.version.removePrefix("v")} is ready", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        if (u is UpdateState.Available) Button(
                            onClick = { vm.installUpdate(release) },
                            colors = ButtonDefaults.buttonColors(containerColor = field.accent, contentColor = field.onAccent),
                            shape = RoundedCornerShape(10.dp),
                        ) { Text("Update", fontWeight = FontWeight.Bold) }
                        else Text("Downloading…", Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                    }
                    if (u is UpdateState.Downloading) LinearProgressIndicator(
                        progress = { u.progress }, Modifier.fillMaxWidth().padding(end = 6.dp, bottom = 4.dp), color = field.accent,
                    )
                }
            }
        }
        is UpdateState.UpToDate, is UpdateState.Failed -> {
            val msg = if (u is UpdateState.Failed) u.message else "You have the latest version."
            LaunchedEffect(u) {
                Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                vm.clearUpdateMessage()
            }
        }
        else -> {}
    }
}

@Composable
private fun SectionTitle(text: String, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text.uppercase(), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        action()
    }
}

@Composable
private fun ActiveChip(t: Target, onRemove: () -> Unit) {
    val field = LocalField.current
    val isPartial = t.partialCodes.isNotEmpty()
    Surface(
        shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, if (isPartial) field.partial else MaterialTheme.colorScheme.outline),
    ) {
        Row(Modifier.heightIn(min = 44.dp).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.padding(vertical = 6.dp)) {
                Text(t.sku, fontFamily = Mono, fontSize = 15.sp)
                if (isPartial) Text(
                    "partial · ${t.partialCodes.size} found", fontSize = 11.sp, color = field.partialText,
                )
            }
            // Only the X removes a SKU, so a stray tap on the chip can't delete it.
            IconButton(onClick = onRemove, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Filled.Close, "Remove ${t.sku}", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TickedChip(t: Target, onSearchAgain: () -> Unit) {
    val field = LocalField.current
    Surface(
        onClick = onSearchAgain, shape = RoundedCornerShape(10.dp),
        color = field.exact.copy(alpha = if (field.dark) 0.16f else 0.22f),
    ) {
        Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CheckCircle, null, Modifier.size(18.dp), tint = if (field.dark) field.exact else Color(0xFF13773D))
            Spacer(Modifier.width(6.dp))
            Text(t.sku, fontFamily = Mono, fontSize = 15.sp)
        }
    }
}

@Composable
private fun EmptyState() {
    Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.Inventory2, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Text("Type the SKUs you need, then tap Scan", style = MaterialTheme.typography.bodyLarge)
        Text(
            "Sweep the camera across the cartons. The phone buzzes when it reads a match.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun KindBadge(partial: Boolean) {
    val field = LocalField.current
    Text(
        if (partial) "PARTIAL" else "EXACT",
        Modifier.clip(RoundedCornerShape(6.dp)).background(if (partial) field.partial else field.exact).padding(horizontal = 8.dp, vertical = 4.dp),
        color = Color(0xFF0E1116), fontSize = 11.sp, fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun rememberSnapshot(vm: ScanViewModel, item: FoundItem, sample: Int): Bitmap? {
    val bmp by produceState<Bitmap?>(null, item.id, sample) {
        // The file may still be writing just after a match, so retry briefly.
        repeat(10) {
            value = withContext(Dispatchers.IO) { vm.loadSnapshot(item, sample) }
            if (value != null) return@produceState
            kotlinx.coroutines.delay(200)
        }
    }
    return bmp
}

@Composable
private fun FoundRow(vm: ScanViewModel, f: FoundItem, onClick: () -> Unit) {
    val thumb = rememberSnapshot(vm, f, sample = 6)
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(f.time))
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.size(52.dp), shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                thumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop) }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                // For a partial match the full code on the box is what matters; the typed piece goes underneath.
                Text(if (f.partial) f.seenText else f.sku, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(if (f.partial) "Searched ${f.sku}" else null, f.qty?.let { "Qty $it" }, time).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            KindBadge(f.partial)
        }
    }
}

@Composable
fun SnapshotDialog(vm: ScanViewModel, f: FoundItem, onDismiss: () -> Unit) {
    val img = rememberSnapshot(vm, f, sample = 1)
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                if (f.partial) Text("Partial match", style = MaterialTheme.typography.labelLarge, color = LocalField.current.partialText)
                Text((if (f.partial) f.seenText else f.sku) + (f.qty?.let { ", $it" } ?: ""), fontFamily = Mono)
            }
        },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))) {
                    img?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
                }
                Spacer(Modifier.height(8.dp))
                if (f.partial) Text("You searched for \"${f.sku}\"")
                Text("Found at " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(f.time)))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = {
            if (f.snapshot != null) TextButton(onClick = {
                scope.launch {
                    val ok = vm.saveToPhotos(f)
                    Toast.makeText(ctx, if (ok) "Saved to Photos" else "Couldn't save the photo", Toast.LENGTH_SHORT).show()
                }
            }) { Text("Save to Photos") }
        },
    )
}
