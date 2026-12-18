package com.sahayak.app

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Medical Watch: free sources se nayi medical khabrein/research laata hai aur phone me rakhta hai. */
object MedWatch {
    private const val PREFS = "sahayak_medwatch"
    private const val UA = "Mozilla/5.0 (Linux; Android 12; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    private const val MAX_BODY = 3_000_000
    private const val PUBMED_GAP_MS = 400L
    private const val NEWS_GAP_MS = 150L
    private const val SPEC_DAYS = 30
    private const val TOPIC_DAYS = 90
    private const val PER_SEARCH = 6
    private const val MAX_PUBMED_IDS = 120

    private val busy = AtomicBoolean(false)
    val running: Boolean get() = busy.get()

    private val client: OkHttpClient by lazy {
        GeminiLive.newClient().newBuilder().callTimeout(30, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------- Watchlist ----------

    /** Jin specialties par nazar hai. Pehli baar: saari (General Medicine ke liye). */
    fun specialtiesOn(c: Context): Set<String> =
        prefs(c).getStringSet("specs", null)?.toSet() ?: MedWatchLogic.SPECIALTY_NAMES.toSet()

    fun setSpecialty(c: Context, name: String, on: Boolean) {
        val now = specialtiesOn(c).toMutableSet()
        if (on) now += name else now -= name
        prefs(c).edit().putStringSet("specs", now).apply()
    }

    fun topics(c: Context): List<String> {
        val raw = prefs(c).getString("topics", "[]").orEmpty()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveTopics(c: Context, list: List<String>) {
        prefs(c).edit().putString("topics", JSONArray(list).toString()).apply()
    }

    /** Topic jodo. Galti ho to seedhi bhasha me line, theek ho to khaali. */
    fun addTopic(c: Context, typed: String): String {
        val now = topics(c)
        val problem = MedWatchLogic.topicProblem(typed, now)
        if (problem.isNotEmpty()) return problem
        saveTopics(c, now + MedWatchLogic.cleanTopic(typed))
        return ""
    }

    fun removeTopic(c: Context, topic: String) {
        saveTopics(c, topics(c).filter { !it.equals(topic, ignoreCase = true) })
        // Us topic se mili khabrein "Mere topic" me na rahein
        val items = items(c).map { if (topic in it.topics) it.copy(topics = it.topics.filter { t -> !t.equals(topic, ignoreCase = true) }) else it }
        saveItems(c, items)
    }

    // ---------- Khabrein ----------

    fun items(c: Context): List<MedWatchLogic.Item> = MedWatchLogic.decode(prefs(c).getString("items", "[]").orEmpty())

    private fun saveItems(c: Context, items: List<MedWatchLogic.Item>) {
        prefs(c).edit().putString("items", MedWatchLogic.encode(items)).apply()
    }

    fun markSeen(c: Context, id: String) {
        saveItems(c, items(c).map { if (it.id == id && !it.seen) it.copy(seen = true) else it })
    }

    fun markAllSeen(c: Context) {
        saveItems(c, items(c).map { it.copy(seen = true) })
    }

    fun lastRun(c: Context): Long = prefs(c).getLong("last", 0L)

    /** Pichhli khoj me kaunsa source chala, kaunsa nahi (har line alag). */
    fun lastLines(c: Context): List<String> = prefs(c).getString("lines", "").orEmpty().lines().filter { it.isNotBlank() }

    // ---------- Internet ----------

    private class Got(val body: String?, val code: Int, val error: String)

    private fun get(url: String): Got = try {
        client.newCall(Request.Builder().url(url).header("User-Agent", UA).header("Accept", "*/*").build()).execute().use { r ->
            if (r.isSuccessful) Got(r.body?.string()?.take(MAX_BODY), r.code, "") else Got(null, r.code, "server ne ${r.code} diya")
        }
    } catch (e: java.io.IOException) {
        Got(null, 0, "internet nahi mila")
    } catch (e: RuntimeException) {
        Got(null, 0, "address galat")
    }

    private fun pause(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun line(name: String, ok: Int, total: Int, count: Int, err: String): String = when {
        total == 0 -> ""
        ok == 0 -> "❌ $name: nahi mila ($err)"
        ok < total -> "⚠️ $name: $ok/$total khoj chali, $count khabar ($err)"
        else -> "✅ $name: $count khabar"
    }

    class Report(val lines: List<String>, val added: Int, val total: Int)

    /** Sab sources se nayi khabrein lao, purani se jodo, save karo. Pehle se chal rahi ho to null. */
    fun refresh(c: Context): Report? {
        if (!busy.compareAndSet(false, true)) return null
        try {
            val now = System.currentTimeMillis()
            val old = items(c)
            val fresh = ArrayList<MedWatchLogic.Item>()
            val lines = ArrayList<String>()
            val topicList = topics(c)

            // 1) Google News: guideline, approval, safety, outbreak, India
            var ok = 0
            var cnt = 0
            var err = ""
            for (q in MedWatchLogic.NEWS_QUERIES) {
                val g = get(MedWatchLogic.newsUrl(q.query))
                val body = g.body
                if (body != null) {
                    val got = MedWatchLogic.fromNews(body, q.india)
                    ok++
                    cnt += got.size
                    fresh += got
                } else {
                    err = g.error
                }
                pause(NEWS_GAP_MS)
            }
            lines += line("Google News", ok, MedWatchLogic.NEWS_QUERIES.size, cnt, err)

            // 2) Apne topics ki khabar
            ok = 0
            cnt = 0
            err = ""
            for (t in topicList) {
                val g = get(MedWatchLogic.newsUrl(MedWatchLogic.topicNewsQuery(t), 14))
                val body = g.body
                if (body != null) {
                    val got = MedWatchLogic.fromNews(body, false, t)
                    ok++
                    cnt += got.size
                    fresh += got
                } else {
                    err = g.error
                }
                pause(NEWS_GAP_MS)
            }
            lines += line("Mere topics ki khabar", ok, topicList.size, cnt, err)

            // 3) PubMed: har specialty aur topic ke guideline / meta-analysis / RCT
            val idSpecs = LinkedHashMap<String, MutableList<String>>()
            val idTopics = LinkedHashMap<String, MutableList<String>>()
            val on = specialtiesOn(c)
            val specs = MedWatchLogic.SPECIALTIES.filter { it.name in on }
            var searchOk = 0
            var searchErr = ""
            for (s in specs) {
                val g = get(MedWatchLogic.esearchUrl(MedWatchLogic.specialtyTerm(s), SPEC_DAYS, PER_SEARCH))
                val body = g.body
                if (body != null) {
                    searchOk++
                    MedWatchLogic.parseIds(body).forEach { idSpecs.getOrPut(it) { ArrayList() } += s.name }
                } else {
                    searchErr = g.error
                }
                pause(PUBMED_GAP_MS)
            }
            for (t in topicList) {
                val g = get(MedWatchLogic.esearchUrl(MedWatchLogic.topicTerm(t), TOPIC_DAYS, PER_SEARCH))
                val body = g.body
                if (body != null) {
                    searchOk++
                    MedWatchLogic.parseIds(body).forEach { idTopics.getOrPut(it) { ArrayList() } += t }
                } else {
                    searchErr = g.error
                }
                pause(PUBMED_GAP_MS)
            }
            val searches = specs.size + topicList.size
            val ids = (idSpecs.keys + idTopics.keys).distinct().take(MAX_PUBMED_IDS)
            var pubmedItems = 0
            var summaryErr = ""
            for (chunk in ids.chunked(60)) {
                val g = get(MedWatchLogic.esummaryUrl(chunk))
                val body = g.body
                if (body != null) {
                    val got = MedWatchLogic.fromPubmed(body, idSpecs, idTopics)
                    pubmedItems += got.size
                    fresh += got
                } else {
                    summaryErr = g.error
                }
                pause(PUBMED_GAP_MS)
            }
            val pubmedLine = line("PubMed (research)", searchOk, searches, pubmedItems, searchErr)
            lines += if (summaryErr.isNotEmpty() && ids.isNotEmpty() && pubmedItems == 0) "❌ PubMed: detail nahi mili ($summaryErr)" else pubmedLine

            // 4) FDA: gambhir (Class I) dawai recall
            val r = get(MedWatchLogic.recallUrl(now))
            val rb = r.body
            if (rb != null) {
                val got = MedWatchLogic.fromRecalls(rb)
                fresh += got
                lines += "✅ FDA recall: ${got.size} khabar"
            } else if (r.code == 404) {
                lines += "✅ FDA recall: is mahine koi gambhir recall nahi"
            } else {
                lines += "❌ FDA recall: nahi mila (${r.error})"
            }

            val merged = MedWatchLogic.merge(old, fresh, now)
            val oldIds = old.map { it.id }.toSet()
            val added = merged.count { it.id !in oldIds }
            saveItems(c, merged)
            prefs(c).edit().putLong("last", now).putString("lines", lines.filter { it.isNotEmpty() }.joinToString("\n")).apply()
            return Report(lines, added, merged.size)
        } finally {
            busy.set(false)
        }
    }
}
