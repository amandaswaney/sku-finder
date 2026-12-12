package app.skufinder

import android.app.Application
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A SKU being searched for. An exact match ticks it off ([foundAt]). A partial search ("INK") stays open and
 * collects every different full code it finds in [partialCodes], since one piece can match many cartons.
 */
data class Target(val sku: String, val foundAt: Long? = null, val partialCodes: List<String> = emptyList())

data class FoundItem(
    val id: Long,
    val sku: String,
    val seenText: String,
    val qty: String?,
    val time: Long,
    val snapshot: File?,
    /** True when what was typed is only part of the printed code; [seenText] holds the full code. */
    val partial: Boolean = false,
)

data class FrameState(val lines: List<OcrLine> = emptyList(), val hits: List<MatchHit> = emptyList())

/** The match banner on the scanner. Scanning continues while it shows. */
data class Banner(val hit: MatchHit, val image: Bitmap?, val item: FoundItem)

data class AddResult(val error: String? = null, val warning: String? = null)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Updater.Release) : UpdateState
    data class Downloading(val release: Updater.Release, val progress: Float) : UpdateState
    data class Failed(val message: String) : UpdateState
}

class ScanViewModel(app: Application) : AndroidViewModel(app) {
    val settings = Settings(app)
    private val store = ListStore(app.filesDir)

    val targets = mutableStateListOf<Target>()
    val found = mutableStateListOf<FoundItem>()

    var frame by mutableStateOf(FrameState())
        private set
    var banner by mutableStateOf<Banner?>(null)
        private set
    var hint by mutableStateOf<String?>(null)
        private set
    var soundOn by mutableStateOf(settings.soundOn)
        private set
    var themeMode by mutableStateOf(settings.themeMode)
        private set
    var update by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set

    private val alerter = Alerter(app)
    private val snapDir = File(app.filesDir, "snapshots").apply { mkdirs() }

    // A match must show up in 2 of the last 3 frames before we alert. Keyed by "SKU|code".
    private val history = HashMap<String, ArrayDeque<Boolean>>()
    // Codes the user said "Not it" to during this session: never alert on them again.
    private val ignored = HashSet<String>()
    private var lastTextAt = SystemClock.elapsedRealtime()

    /** Read by the camera's background thread, so it's a plain immutable snapshot. */
    @Volatile var activeSkus: List<String> = emptyList()
        private set

    init {
        val saved = store.load()
        targets.addAll(saved.targets)
        found.addAll(saved.found)
        changed(save = false)
    }

    private fun changed(save: Boolean = true) {
        activeSkus = targets.filter { it.foundAt == null }.map { it.sku }
        if (save) {
            val t = targets.toList(); val f = found.toList()
            viewModelScope.launch(Dispatchers.IO) { runCatching { store.save(t, f) } }
        }
    }

    // ---------- List ----------

    /** Adds one or more SKUs (comma or newline separated). */
    fun addTargets(input: String): AddResult {
        val parts = input.split(Regex("[,;\\n]+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return AddResult()
        val tooShort = parts.filter { SkuNormalizer.fuzzy(it).length < SkuMatcher.MIN_LENGTH }
        val added = ArrayList<String>()
        for (p in parts - tooShort.toSet()) {
            val key = SkuNormalizer.fuzzy(p)
            if (targets.none { SkuNormalizer.fuzzy(it.sku) == key }) { targets += Target(p.uppercase()); added += p.uppercase() }
        }
        changed()
        val short = added.filter { SkuNormalizer.fuzzy(it).length < SkuMatcher.SHORT_WARN_LENGTH }
        return AddResult(
            error = if (tooShort.isNotEmpty()) "Too short to search (need ${SkuMatcher.MIN_LENGTH}+ letters/digits): ${tooShort.joinToString()}" else null,
            warning = if (short.isNotEmpty()) "${short.joinToString()} is short, so it may match many different cartons." else null,
        )
    }

    /** Removes a SKU; returns an undo action. */
    fun removeTarget(t: Target): () -> Unit {
        val i = targets.indexOf(t)
        if (i < 0) return {}
        targets.removeAt(i); changed()
        return { targets.add(i.coerceAtMost(targets.size), t); changed() }
    }

    /** Puts a ticked SKU back on the search list (e.g. to find a second carton). */
    fun searchAgain(t: Target) {
        val i = targets.indexOf(t)
        if (i >= 0) { targets[i] = t.copy(foundAt = null); changed() }
    }

    /** Clears the SKU list (found history stays); returns an undo action. */
    fun clearAll(): () -> Unit {
        val copy = targets.toList()
        targets.clear(); history.clear(); changed()
        return { targets.clear(); targets.addAll(copy); changed() }
    }

    fun clearFound(): () -> Unit {
        val copy = found.toList()
        found.clear(); changed()
        return { found.clear(); found.addAll(copy); changed() }
    }

    // ---------- Settings ----------

    fun toggleSound() { soundOn = !soundOn; settings.soundOn = soundOn }

    /** The toggle flips between dark and light; [ThemeMode.SYSTEM] is only the first-run default. */
    fun toggleTheme(currentlyDark: Boolean) {
        themeMode = if (currentlyDark) ThemeMode.LIGHT else ThemeMode.DARK
        settings.themeMode = themeMode
    }

    // ---------- Scanning ----------

    private fun key(target: String, code: String) = "$target|$code"

    /**
     * Called on the main thread with matches already computed on the camera thread.
     * [snapshot] grabs the current preview picture (main thread only).
     */
    fun onFrame(lines: List<OcrLine>, hits: List<MatchHit>, snapshot: () -> Bitmap?) {
        updateHint(lines)
        val active = targets.filter { it.foundAt == null }
        // Drop partial hits for codes already found or rejected, so a partial search moves on to new cartons.
        val live = hits.filter { h ->
            val t = active.firstOrNull { it.sku == h.target } ?: return@filter false
            when (h.kind) {
                MatchKind.PARTIAL -> key(h.target, h.code) !in ignored && t.partialCodes.none { SkuNormalizer.fuzzy(it) == h.code }
                MatchKind.EXACT -> key(h.target, h.code) !in ignored
                MatchKind.NEAR -> true
            }
        }
        frame = FrameState(lines, live)

        val seenKeys = live.filter { it.kind != MatchKind.NEAR }.map { key(it.target, it.code) }.toSet()
        for (k in seenKeys) history.getOrPut(k) { ArrayDeque() }
        var confirmed: MatchHit? = null
        val it = history.entries.iterator()
        while (it.hasNext()) {
            val (k, h) = it.next()
            h.addLast(k in seenKeys)
            while (h.size > 3) h.removeFirst()
            if (h.none { b -> b }) { it.remove(); continue }
            if (confirmed == null && k in seenKeys && h.count { b -> b } >= 2) {
                confirmed = live.first { m -> m.kind != MatchKind.NEAR && key(m.target, m.code) == k }
            }
        }
        confirmed?.let { onConfirmed(it, snapshot()) }
    }

    private fun updateHint(lines: List<OcrLine>) {
        val now = SystemClock.elapsedRealtime()
        if (lines.isNotEmpty()) lastTextAt = now
        hint = when {
            lines.isEmpty() && now - lastTextAt > 1500 -> "No text in view. Point at the carton label."
            lines.isNotEmpty() && lines.map { it.confidence }.average() < 0.55 -> "Text looks blurry. Hold steady or tap to focus."
            else -> null
        }
    }

    private fun onConfirmed(hit: MatchHit, raw: Bitmap?) {
        history.remove(key(hit.target, hit.code))
        val partial = hit.kind == MatchKind.PARTIAL
        val image = raw?.let { drawHighlight(it, hit.box, partial) }
        val now = System.currentTimeMillis()
        val file = File(snapDir, "${hit.target.replace(Regex("[^A-Za-z0-9]"), "_")}_$now.jpg")
        val item = FoundItem(now, hit.target, hit.seenText, hit.qty, now, if (image != null) file else null, partial)
        val i = targets.indexOfFirst { it.sku == hit.target }
        if (i >= 0) {
            val t = targets[i]
            targets[i] = if (partial) t.copy(partialCodes = t.partialCodes + hit.seenText) else t.copy(foundAt = now)
        }
        found.add(0, item)
        banner = Banner(hit, image, item)
        alerter.fire(soundOn, partial)
        if (image != null) viewModelScope.launch(Dispatchers.IO) {
            file.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        }
        changed()
    }

    fun dismissBanner(b: Banner? = banner) { if (banner == b) banner = null }

    /** "Not it": undo the match and don't alert on that code again this session. */
    fun rejectBanner(b: Banner) {
        dismissBanner(b)
        ignored += key(b.hit.target, b.hit.code)
        found.removeAll { it.id == b.item.id }
        val i = targets.indexOfFirst { it.sku == b.hit.target }
        if (i >= 0) {
            val t = targets[i]
            targets[i] = if (b.item.partial) t.copy(partialCodes = t.partialCodes - b.hit.seenText) else t.copy(foundAt = null)
        }
        b.item.snapshot?.let { f -> viewModelScope.launch(Dispatchers.IO) { f.delete() } }
        changed()
    }

    fun onScannerClosed() { banner = null; history.clear(); frame = FrameState() }

    private fun drawHighlight(src: Bitmap, box: Box?, partial: Boolean): Bitmap {
        val bmp = src.copy(Bitmap.Config.ARGB_8888, true)
        if (box != null) {
            val c = Canvas(bmp)
            val pad = 12f
            val r = RectF(box.left - pad, box.top - pad, box.right + pad, box.bottom + pad)
            c.drawRoundRect(r, 16f, 16f, Paint().apply {
                style = Paint.Style.STROKE; strokeWidth = 10f; isAntiAlias = true
                color = if (partial) 0xFF4FA8FF.toInt() else 0xFF2BD576.toInt()
            })
        }
        return bmp
    }

    /** Decodes a saved snapshot; [sample] > 1 shrinks it for thumbnails. */
    fun loadSnapshot(item: FoundItem, sample: Int = 1): Bitmap? = item.snapshot?.takeIf { it.exists() }?.let {
        BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** Copies a snapshot into the phone's Photos (Pictures/SKU Finder). */
    suspend fun saveToPhotos(item: FoundItem): Boolean = withContext(Dispatchers.IO) {
        val f = item.snapshot?.takeIf { it.exists() } ?: return@withContext false
        val resolver = getApplication<Application>().contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, f.name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SKU Finder")
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
        resolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } } != null
    }

    // ---------- Updates ----------

    /** Checks GitHub for a newer release. Automatic checks run at most every 12 hours. */
    fun checkForUpdate(manual: Boolean) {
        if (update is UpdateState.Checking || update is UpdateState.Downloading) return
        val now = System.currentTimeMillis()
        if (!manual && now - settings.lastUpdateCheck < 12 * 3600_000L) return
        update = UpdateState.Checking
        viewModelScope.launch {
            update = runCatching { Updater.latest() }.fold(
                onSuccess = { r ->
                    settings.lastUpdateCheck = now
                    if (r != null && Updater.isNewer(r.version, BuildConfig.VERSION_NAME)) UpdateState.Available(r)
                    else if (manual) UpdateState.UpToDate else UpdateState.Idle
                },
                onFailure = { if (manual) UpdateState.Failed("Couldn't check for updates. Are you online?") else UpdateState.Idle },
            )
        }
    }

    fun installUpdate(release: Updater.Release) {
        val ctx = getApplication<Application>()
        if (!Updater.canInstall(ctx)) {
            update = UpdateState.Failed("Allow SKU Finder to install updates, then tap Update again.")
            Updater.openInstallPermission(ctx)
            update = UpdateState.Available(release)
            return
        }
        update = UpdateState.Downloading(release, 0f)
        viewModelScope.launch {
            runCatching { Updater.download(ctx, release) { p -> viewModelScope.launch { update = UpdateState.Downloading(release, p) } } }
                .onSuccess { apk -> update = UpdateState.Available(release); Updater.install(ctx, apk) }
                .onFailure { update = UpdateState.Failed("Download failed. Try again on a better connection.") }
        }
    }

    fun clearUpdateMessage() {
        if (update is UpdateState.UpToDate || update is UpdateState.Failed) update = UpdateState.Idle
    }

    override fun onCleared() { alerter.release() }
}
