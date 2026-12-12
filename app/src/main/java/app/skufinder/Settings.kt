package app.skufinder

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class ThemeMode { SYSTEM, DARK, LIGHT }

/** Small preferences: sound, theme, last zoom, last update check. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var soundOn: Boolean
        get() = prefs.getBoolean("sound", true)
        set(v) = prefs.edit().putBoolean("sound", v).apply()

    var themeMode: ThemeMode
        get() = runCatching { ThemeMode.valueOf(prefs.getString("theme", null) ?: "SYSTEM") }.getOrDefault(ThemeMode.SYSTEM)
        set(v) = prefs.edit().putString("theme", v.name).apply()

    var zoomRatio: Float
        get() = prefs.getFloat("zoom", 1f)
        set(v) = prefs.edit().putFloat("zoom", v).apply()

    var lastUpdateCheck: Long
        get() = prefs.getLong("updateCheck", 0L)
        set(v) = prefs.edit().putLong("updateCheck", v).apply()
}

/**
 * Keeps the SKU list and found history on disk, so nothing is lost when Android closes the app in the
 * background. Plain JSON: a few dozen entries at most, written on every change.
 */
class ListStore(dir: File) {
    private val file = File(dir, "list.json")

    data class Saved(val targets: List<Target>, val found: List<FoundItem>)

    fun load(): Saved = runCatching {
        if (!file.exists()) return Saved(emptyList(), emptyList())
        val root = JSONObject(file.readText())
        val targets = root.optJSONArray("targets").objects().map { o ->
            Target(
                sku = o.getString("sku"),
                foundAt = if (o.has("foundAt")) o.getLong("foundAt") else null,
                partialCodes = o.optJSONArray("partialCodes").strings(),
            )
        }
        val found = root.optJSONArray("found").objects().map { o ->
            FoundItem(
                id = o.getLong("id"), sku = o.getString("sku"), seenText = o.getString("seenText"),
                qty = o.optString("qty").ifEmpty { null }, time = o.getLong("time"),
                snapshot = o.optString("snapshot").ifEmpty { null }?.let(::File),
                partial = o.optBoolean("partial"),
            )
        }
        Saved(targets, found)
    }.getOrElse { Saved(emptyList(), emptyList()) }

    fun save(targets: List<Target>, found: List<FoundItem>) {
        val root = JSONObject()
        root.put("targets", JSONArray().apply {
            targets.forEach { t ->
                put(JSONObject().apply {
                    put("sku", t.sku)
                    t.foundAt?.let { put("foundAt", it) }
                    put("partialCodes", JSONArray(t.partialCodes))
                })
            }
        })
        root.put("found", JSONArray().apply {
            found.forEach { f ->
                put(JSONObject().apply {
                    put("id", f.id); put("sku", f.sku); put("seenText", f.seenText)
                    f.qty?.let { put("qty", it) }
                    put("time", f.time)
                    f.snapshot?.let { put("snapshot", it.path) }
                    put("partial", f.partial)
                })
            }
        })
        val tmp = File(file.parentFile, "list.json.tmp")
        tmp.writeText(root.toString())
        tmp.renameTo(file)
    }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }
    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }
}
