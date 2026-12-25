package com.dragony.gunluk.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArraySet

/**
 * All entries, kept in memory and saved to filesDir/gnl_entries.json (on the phone only).
 * Thread-safe for the small amounts a diary holds. Listeners are told after every change.
 */
object GnlStore {

    fun interface Listener {
        fun onGnlChanged()
    }

    private const val FILE = "gnl_entries.json"
    private const val FORMAT = "gunluk-backup"
    private const val VERSION = 1

    private val lock = Any()
    private var entries: MutableList<GnlEntry>? = null
    private var customTags: MutableList<String> = mutableListOf()
    private var nextId: Long = 1L
    private val listeners = CopyOnWriteArraySet<Listener>()

    fun addListener(l: Listener) { listeners += l }
    fun removeListener(l: Listener) { listeners -= l }
    private fun changed() { listeners.forEach { it.onGnlChanged() } }

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, FILE)

    private fun ensure(ctx: Context): MutableList<GnlEntry> {
        entries?.let { return it }
        val list = mutableListOf<GnlEntry>()
        val tags = mutableListOf<String>()
        try {
            val f = file(ctx)
            if (f.exists()) {
                val root = JSONObject(f.readText(Charsets.UTF_8))
                parseInto(root, list, tags)
            }
        } catch (e: Exception) {
            // unreadable file: start empty rather than crash
        }
        entries = list
        customTags = tags
        nextId = (list.maxOfOrNull { it.id } ?: 0L) + 1L
        return list
    }

    private fun persist(ctx: Context) {
        val list = entries ?: return
        val f = file(ctx)
        val tmp = File(f.parentFile, "$FILE.tmp")
        try {
            tmp.writeText(toJson(list, customTags).toString(), Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                f.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
                tmp.delete()
            }
        } catch (e: Exception) {
            // disk full or similar; keep the in-memory copy
        }
    }

    private val order = compareByDescending<GnlEntry> { it.date }.thenByDescending { it.minute }.thenByDescending { it.id }

    /** Every entry, newest first. */
    fun all(ctx: Context): List<GnlEntry> = synchronized(lock) { ensure(ctx).sortedWith(order) }

    fun count(ctx: Context): Int = synchronized(lock) { ensure(ctx).size }

    fun get(ctx: Context, id: Long): GnlEntry? = synchronized(lock) { ensure(ctx).firstOrNull { it.id == id } }

    /** Entries of one day, newest first. */
    fun onDate(ctx: Context, date: LocalDate): List<GnlEntry> =
        synchronized(lock) { ensure(ctx).filter { it.date == date }.sortedWith(order) }

    /** Entries with from <= date <= to, newest first. */
    fun between(ctx: Context, from: LocalDate, to: LocalDate): List<GnlEntry> =
        synchronized(lock) { ensure(ctx).filter { !it.date.isBefore(from) && !it.date.isAfter(to) }.sortedWith(order) }

    /** Adds (id 0) or replaces an entry. Returns the saved entry with its id. */
    fun save(ctx: Context, e: GnlEntry): GnlEntry {
        val saved = synchronized(lock) {
            val list = ensure(ctx)
            val now = System.currentTimeMillis()
            val clean = e.copy(
                mood = e.mood.coerceIn(1, 5),
                minute = e.minute.coerceIn(0, 24 * 60 - 1),
                tags = e.tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                note = e.note.trimEnd(),
            )
            val out = if (clean.id == 0L) {
                clean.copy(id = nextId++, created = now, updated = now)
            } else {
                val old = list.firstOrNull { it.id == clean.id }
                clean.copy(created = old?.created ?: now, updated = now)
            }
            list.removeAll { it.id == out.id }
            list += out
            out.tags.filter { GnlTags.isCustom(it) }.forEach { if (it !in customTags) customTags += it }
            persist(ctx)
            out
        }
        changed()
        return saved
    }

    fun delete(ctx: Context, id: Long): GnlEntry? {
        val removed = synchronized(lock) {
            val list = ensure(ctx)
            val e = list.firstOrNull { it.id == id }
            if (e != null) {
                list.remove(e)
                persist(ctx)
            }
            e
        }
        if (removed != null) changed()
        return removed
    }

    /** Puts a deleted entry back (undo), keeping its id. */
    fun restore(ctx: Context, e: GnlEntry) {
        synchronized(lock) {
            val list = ensure(ctx)
            list.removeAll { it.id == e.id }
            list += e
            if (e.id >= nextId) nextId = e.id + 1
            persist(ctx)
        }
        changed()
    }

    fun clearAll(ctx: Context) {
        synchronized(lock) {
            ensure(ctx).clear()
            customTags.clear()
            nextId = 1L
            persist(ctx)
        }
        changed()
    }

    /** Custom tag ids ("c:Name") the user has made, in the order they were added. */
    fun customTags(ctx: Context): List<String> = synchronized(lock) { ensure(ctx); customTags.toList() }

    fun addCustomTag(ctx: Context, name: String): String? {
        val n = name.trim().take(24)
        if (n.isEmpty()) return null
        val id = GnlTags.customId(n)
        synchronized(lock) {
            ensure(ctx)
            if (customTags.none { it.equals(id, ignoreCase = true) }) customTags += id
            persist(ctx)
        }
        changed()
        return synchronized(lock) { customTags.firstOrNull { it.equals(id, ignoreCase = true) } ?: id }
    }

    fun removeCustomTag(ctx: Context, id: String) {
        synchronized(lock) {
            ensure(ctx)
            customTags.remove(id)
            persist(ctx)
        }
        changed()
    }

    /* ---------------- Backup ---------------- */

    private fun toJson(list: List<GnlEntry>, tags: List<String>): JSONObject {
        val arr = JSONArray()
        list.sortedWith(order).forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("date", e.date.toString())
                put("minute", e.minute)
                put("mood", e.mood)
                put("tags", JSONArray(e.tags))
                put("note", e.note)
                put("created", e.created)
                put("updated", e.updated)
            })
        }
        return JSONObject().apply {
            put("format", FORMAT)
            put("version", VERSION)
            put("entries", arr)
            put("customTags", JSONArray(tags))
        }
    }

    private fun parseInto(root: JSONObject, list: MutableList<GnlEntry>, tags: MutableList<String>) {
        val arr = root.optJSONArray("entries") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val date = try { LocalDate.parse(o.optString("date")) } catch (e: Exception) { null } ?: continue
            val tagArr = o.optJSONArray("tags")
            val t = ArrayList<String>()
            if (tagArr != null) for (j in 0 until tagArr.length()) tagArr.optString(j)?.takeIf { it.isNotBlank() }?.let { t += it }
            list += GnlEntry(
                id = o.optLong("id", 0L),
                date = date,
                minute = o.optInt("minute", 12 * 60).coerceIn(0, 24 * 60 - 1),
                mood = o.optInt("mood", 3).coerceIn(1, 5),
                tags = t,
                note = o.optString("note", ""),
                created = o.optLong("created", 0L),
                updated = o.optLong("updated", 0L),
            )
        }
        val ct = root.optJSONArray("customTags")
        if (ct != null) for (j in 0 until ct.length()) ct.optString(j)?.takeIf { GnlTags.isCustom(it) }?.let { if (it !in tags) tags += it }
        list.flatMap { it.tags }.filter { GnlTags.isCustom(it) }.forEach { if (it !in tags) tags += it }
    }

    fun exportJson(ctx: Context): String = synchronized(lock) { toJson(ensure(ctx), customTags).toString(2) }

    /**
     * Adds the entries of a backup. An entry identical in date, time and mood to one already here
     * is skipped. Returns how many were added, or -1 when the text is not a Günlük backup.
     */
    fun importJson(ctx: Context, text: String): Int {
        val root = try { JSONObject(text) } catch (e: Exception) { return -1 }
        if (root.optString("format") != FORMAT && !root.has("entries")) return -1
        val incoming = mutableListOf<GnlEntry>()
        val tags = mutableListOf<String>()
        try { parseInto(root, incoming, tags) } catch (e: Exception) { return -1 }
        var added = 0
        synchronized(lock) {
            val list = ensure(ctx)
            for (e in incoming) {
                val dup = list.any { it.date == e.date && it.minute == e.minute && it.mood == e.mood && it.note == e.note }
                if (dup) continue
                list += e.copy(id = nextId++)
                added++
            }
            tags.forEach { if (it !in customTags) customTags += it }
            persist(ctx)
        }
        changed()
        return added
    }

    /** A CSV of every entry (date, time, mood, mood name, tags, note), oldest first. */
    fun exportCsv(ctx: Context): String {
        val list = all(ctx).reversed()
        val sb = StringBuilder()
        sb.append('\uFEFF') // so spreadsheet apps read UTF-8
        sb.append("date,time,mood,mood_name,tags,note\n")
        for (e in list) {
            val time = GnlPrefs.formatMinute(e.minute)
            val moodName = ctx.getString(e.moodEnum.label)
            val tagText = e.tags.joinToString("; ") { GnlTags.label(ctx, it) }
            sb.append(e.date).append(',').append(time).append(',').append(e.mood).append(',')
                .append(csv(moodName)).append(',').append(csv(tagText)).append(',').append(csv(e.note)).append('\n')
        }
        return sb.toString()
    }

    private fun csv(s: String): String = "\"" + s.replace("\"", "\"\"") + "\""

    /** Now as (date, minute of day). */
    fun nowParts(): Pair<LocalDate, Int> {
        val n = LocalDateTime.now()
        return n.toLocalDate() to (n.hour * 60 + n.minute)
    }
}
