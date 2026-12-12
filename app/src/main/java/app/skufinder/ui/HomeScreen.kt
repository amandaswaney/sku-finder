package app.skufinder.ui

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.skufinder.FoundItem
import app.skufinder.ScanViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(vm: ScanViewModel, onScan: () -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var viewing by remember { mutableStateOf<FoundItem?>(null) }
    val active = vm.targets.count { it.foundAt == null }

    fun add() {
        error = vm.addTargets(input)
        if (error == null) input = ""
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SKU Finder") },
                actions = {
                    if (vm.targets.isNotEmpty()) TextButton(onClick = { vm.clearAll() }) { Text("Clear list") }
                },
            )
        },
        floatingActionButton = {
            if (active > 0) ExtendedFloatingActionButton(
                onClick = onScan,
                icon = { Icon(Icons.Filled.DocumentScanner, null) },
                text = { Text("Scan for $active SKU" + if (active > 1) "s" else "") },
            )
        },
    ) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 8.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it; error = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("SKU / item number") },
                    placeholder = { Text("e.g. INK-30-BU") },
                    singleLine = true,
                    isError = error != null,
                    supportingText = { Text(error ?: "Add several at once with commas. Dashes and spaces don't matter. Part of a code works too.") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { add() }),
                    trailingIcon = { IconButton(onClick = { add() }, enabled = input.isNotBlank()) { Icon(Icons.Filled.Add, "Add SKU") } },
                )
            }
            if (vm.targets.isNotEmpty()) item {
                Text("Looking for", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    vm.targets.forEach { t ->
                        if (t.foundAt == null) {
                            InputChip(
                                selected = false,
                                onClick = { vm.removeTarget(t) },
                                label = { Text(t.sku) },
                                trailingIcon = { Icon(Icons.Filled.Close, "Remove", Modifier.size(18.dp)) },
                            )
                        } else {
                            FilterChip(
                                selected = true,
                                onClick = { vm.searchAgain(t) },
                                label = { Text(t.sku) },
                                leadingIcon = { Icon(Icons.Filled.CheckCircle, null, Modifier.size(18.dp)) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primaryContainer),
                            )
                        }
                    }
                }
                if (vm.targets.any { it.foundAt != null }) Text(
                    "Tap a ticked SKU to look for it again.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (vm.targets.isEmpty() && vm.found.isEmpty()) item { EmptyState() }
            if (vm.found.isNotEmpty()) {
                item {
                    Text("Found (${vm.found.size})", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(vm.found, key = { it.id }) { f -> FoundRow(vm, f) { viewing = f } }
            }
        }
    }
    viewing?.let { SnapshotDialog(vm, it) { viewing = null } }
}

@Composable
private fun EmptyState() {
    Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.Inventory2, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(12.dp))
        Text("Type the SKUs you need, then tap Scan", style = MaterialTheme.typography.bodyLarge)
        Text(
            "Sweep the camera across the cartons. The phone buzzes and beeps when it reads a match.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        )
    }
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
    ElevatedCard(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        ListItem(
            leadingContent = {
                Surface(Modifier.size(56.dp), shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    thumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop) }
                }
            },
            overlineContent = if (f.partial) ({ Text("Partial match", color = MaterialTheme.colorScheme.tertiary) }) else null,
            headlineContent = {
                Text(if (f.partial) "${f.seenText}  (searched ${f.sku})" else f.sku, fontWeight = FontWeight.SemiBold)
            },
            supportingContent = {
                Text(listOfNotNull(f.qty?.let { "Qty $it" }, if (f.partial) null else "Read as \"${f.seenText}\"").joinToString(" · "))
            },
            trailingContent = { Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(f.time))) },
        )
    }
}

@Composable
fun SnapshotDialog(vm: ScanViewModel, f: FoundItem, onDismiss: () -> Unit) {
    val img = rememberSnapshot(vm, f, sample = 1)
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text((if (f.partial) "Partial match: ${f.seenText}" else f.sku) + (f.qty?.let { ", $it" } ?: "")) },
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
