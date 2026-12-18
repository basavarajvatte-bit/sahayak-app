package com.sahayak.app

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Jin logon se mile aur jin jagahon par gaye: sirf logic (Android ke bina), taaki test ho sake. */
object PeopleLogic {
    const val PERSON = "person"
    const val PLACE = "place"

    /** spot: log ke liye "kahan mile", jagah ke liye address ya ilaaka. at: kab mile/gaye. */
    data class Entry(
        val id: String,
        val kind: String,
        val name: String,
        val note: String,
        val spot: String,
        val at: Long,
        val updated: Long,
        val deleted: Boolean = false
    )

    fun create(kind: String, name: String, note: String, spot: String, at: Long, now: Long): Entry =
        Entry(UUID.randomUUID().toString().take(10), kind, name.trim().take(80), note.trim().take(1000), spot.trim().take(120), at, now)

    fun edit(old: Entry, name: String, note: String, spot: String, now: Long): Entry =
        old.copy(name = name.trim().take(80), note = note.trim().take(1000), spot = spot.trim().take(120), updated = now)

    /** Hatana: asli entry nahi mitati, "hata diya" ka nishaan lagta hai, taaki doosre phone par bhi hate. */
    fun remove(old: Entry, now: Long): Entry = old.copy(deleted = true, updated = now)

    fun toJson(e: Entry): JSONObject = JSONObject()
        .put("id", e.id).put("kind", e.kind).put("name", e.name).put("note", e.note)
        .put("spot", e.spot).put("at", e.at).put("updated", e.updated).put("deleted", e.deleted)

    fun fromJson(o: JSONObject): Entry? {
        val id = o.optString("id")
        val name = o.optString("name")
        val kind = o.optString("kind")
        if (id.isBlank() || name.isBlank() || (kind != PERSON && kind != PLACE)) return null
        return Entry(id, kind, name, o.optString("note"), o.optString("spot"), o.optLong("at"), o.optLong("updated"), o.optBoolean("deleted"))
    }

    fun encode(list: List<Entry>): String = JSONArray(list.map { toJson(it) }).toString(2)

    fun decode(text: String): List<Entry> = try {
        val array = JSONArray(text)
        (0 until array.length()).mapNotNull { fromJson(array.getJSONObject(it)) }
    } catch (e: JSONException) {
        emptyList()
    }

    /** Do list jodo: har id ke liye jo naya badla ho wahi rahe. Barabar ho to pehli (apni) rahe. */
    fun merge(mine: List<Entry>, theirs: List<Entry>): List<Entry> {
        val best = LinkedHashMap<String, Entry>()
        for (e in mine + theirs) {
            val old = best[e.id]
            if (old == null || e.updated > old.updated) best[e.id] = e
        }
        return best.values.toList()
    }

    /** Dikhne wali list: hate hue nahi, kind aur khoj se chhani hui, naye pehle. */
    fun visible(list: List<Entry>, kind: String?, query: String): List<Entry> {
        val q = query.trim().lowercase()
        return list.filter { !it.deleted && (kind == null || it.kind == kind) }
            .filter { q.isEmpty() || it.name.lowercase().contains(q) || it.note.lowercase().contains(q) || it.spot.lowercase().contains(q) }
            .sortedByDescending { it.at }
    }

    fun dayText(at: Long): String = SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(Date(at))

    /** GitHub par seedha padhne layak page. */
    fun markdown(list: List<Entry>): String {
        val sb = StringBuilder("# Sahayak: People and Places\n")
        section(sb, "People I met", visible(list, PERSON, ""))
        section(sb, "Places I visited", visible(list, PLACE, ""))
        return sb.toString()
    }

    private fun section(sb: StringBuilder, title: String, items: List<Entry>) {
        sb.append("\n## ").append(title).append(" (").append(items.size).append(")\n\n")
        if (items.isEmpty()) sb.append("_Nothing yet._\n")
        for (e in items) {
            sb.append("- **").append(oneLine(e.name)).append("**")
            if (e.spot.isNotBlank()) sb.append(" - ").append(oneLine(e.spot))
            sb.append(" (").append(dayText(e.at)).append(")\n")
            if (e.note.isNotBlank()) sb.append("  ").append(oneLine(e.note)).append("\n")
        }
    }

    private fun oneLine(s: String) = s.replace('\n', ' ').trim()
}
