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

data class Target(val sku: String, val foundAt: Long? = null)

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

data class Alert(val hit: MatchHit, val image: Bitmap?, val item: FoundItem)

class ScanViewModel(app: Application) : AndroidViewModel(app) {
    val targets = mutableStateListOf<Target>()
    val found = mutableStateListOf<FoundItem>()

    var frame by mutableStateOf(FrameState())
        private set
    var alert by mutableStateOf<Alert?>(null)
        private set
    var hint by mutableStateOf<String?>(null)
        private set

    private val alerter = Alerter(app)
    private val snapDir = File(app.filesDir, "snapshots").apply { mkdirs() }

    // Last few frames per SKU: a match must show up in 2 of the last 3 frames before we alert.
    private val history = HashMap<String, ArrayDeque<Boolean>>()
    private var lastTextAt = SystemClock.elapsedRealtime()

    val activeTargets get() = targets.filter { it.foundAt == null }

    /** Adds one or more SKUs (comma or newline separated). Returns an error message, or null. */
    fun addTargets(input: String): String? {
        val parts = input.split(Regex("[,;\\n]+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val tooShort = parts.filter { SkuNormalizer.fuzzy(it).length < SkuMatcher.MIN_LENGTH }
        for (p in parts - tooShort.toSet()) {
            val key = SkuNormalizer.fuzzy(p)
            if (targets.none { SkuNormalizer.fuzzy(it.sku) == key }) targets += Target(p.uppercase())
        }
        return if (tooShort.isNotEmpty())
            "Too short to search safely (need ${SkuMatcher.MIN_LENGTH}+ letters/digits): ${tooShort.joinToString()}"
        else null
    }

    fun removeTarget(t: Target) { targets.remove(t); history.remove(t.sku) }

    /** Tapping a found SKU puts it back on the search list (e.g. to find a second carton). */
    fun searchAgain(t: Target) {
        val i = targets.indexOf(t)
        if (i >= 0) targets[i] = t.copy(foundAt = null)
    }

    fun clearAll() { targets.clear(); history.clear() }

    fun dismissAlert() { alert = null; history.clear() }

    fun onFrame(lines: List<OcrLine>, snapshot: () -> Bitmap?) {
        if (alert != null) return
        val active = activeTargets.map { it.sku }
        val hits = SkuMatcher.findHits(lines, active)
        frame = FrameState(lines, hits)
        updateHint(lines)

        var confirmed: MatchHit? = null
        for (sku in active) {
            val seen = hits.any { it.target == sku && it.kind != MatchKind.NEAR }
            val h = history.getOrPut(sku) { ArrayDeque() }
            h.addLast(seen)
            while (h.size > 3) h.removeFirst()
            if (confirmed == null && seen && h.count { it } >= 2) {
                confirmed = hits.first { it.target == sku && it.kind != MatchKind.NEAR }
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
        val image = raw?.let { drawHighlight(it, hit.box) }
        val now = System.currentTimeMillis()
        val file = File(snapDir, "${hit.target.replace(Regex("[^A-Za-z0-9]"), "_")}_$now.jpg")
        val item = FoundItem(
            now, hit.target, hit.seenText, hit.qty, now, if (image != null) file else null,
            partial = hit.kind == MatchKind.PARTIAL,
        )
        val i = targets.indexOfFirst { it.sku == hit.target }
        if (i >= 0) targets[i] = targets[i].copy(foundAt = now)
        found.add(0, item)
        alert = Alert(hit, image, item)
        history.clear()
        alerter.fire()
        if (image != null) viewModelScope.launch(Dispatchers.IO) {
            file.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        }
    }

    private fun drawHighlight(src: Bitmap, box: Box?): Bitmap {
        val bmp = src.copy(Bitmap.Config.ARGB_8888, true)
        if (box != null) {
            val c = Canvas(bmp)
            val pad = 12f
            val r = RectF(box.left - pad, box.top - pad, box.right + pad, box.bottom + pad)
            c.drawRoundRect(r, 16f, 16f, Paint().apply {
                style = Paint.Style.STROKE; strokeWidth = 10f; color = 0xFF00E676.toInt(); isAntiAlias = true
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

    override fun onCleared() { alerter.release() }
}
