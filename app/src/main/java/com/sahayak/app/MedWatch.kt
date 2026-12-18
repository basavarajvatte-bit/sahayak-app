package com.sahayak.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.TimeZone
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

    const val ACTION_AUTO = "com.sahayak.app.MEDWATCH_AUTO"
    const val ACTION_DIGEST = "com.sahayak.app.MEDWATCH_DIGEST"
    private const val CODE_AUTO = 7_911
    private const val CODE_DIGEST = 7_912
    private const val NOTE_ALERT = 7_920
    private const val NOTE_DIGEST = 7_930
    private const val MAX_ALERTED = 400
    private const val CARD_GAP_MS = 4_000L
    private const val MAX_CARDS = 60
    private const val MAX_SHORTS = 400

    private val busy = AtomicBoolean(false)

    @Volatile
    private var lastAi = 0L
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

    // ---------- Depth card ----------

    fun item(c: Context, id: String): MedWatchLogic.Item? =
        items(c).firstOrNull { it.id == id } ?: saved(c).firstOrNull { it.item.id == id }?.item

    // ---------- Saved ----------

    fun saved(c: Context): List<MedWatchLogic.Saved> = MedWatchLogic.decodeSaved(prefs(c).getString("saved", "[]").orEmpty())

    fun savedNote(c: Context, id: String): String? = saved(c).firstOrNull { it.item.id == id }?.note

    @Synchronized
    fun save(c: Context, item: MedWatchLogic.Item, note: String) {
        val list = MedWatchLogic.withSaved(saved(c), item, note, System.currentTimeMillis())
        prefs(c).edit().putString("saved", MedWatchLogic.encodeSaved(list)).apply()
    }

    @Synchronized
    fun unsave(c: Context, id: String) {
        prefs(c).edit().putString("saved", MedWatchLogic.encodeSaved(saved(c).filter { it.item.id != id })).apply()
    }


    /** Notification se aaye to kis khabar ka card khulna hai (ek baar padhne par mit jaata hai). */
    fun takeOpenId(c: Context): String {
        val id = prefs(c).getString("open_id", "").orEmpty()
        if (id.isNotEmpty()) prefs(c).edit().putString("open_id", "").apply()
        return id
    }

    private fun cardMap(c: Context): JSONObject = try {
        JSONObject(prefs(c).getString("cards", "{}").orEmpty())
    } catch (e: JSONException) {
        JSONObject()
    }

    /** Saare yaad rakhe hue cards (id se). Feed me exam pointer dikhane ke liye. */
    fun cards(c: Context): Map<String, MedWatchLogic.Card> {
        val map = cardMap(c)
        val out = LinkedHashMap<String, MedWatchLogic.Card>()
        for (id in map.keys()) map.optJSONObject(id)?.let { o -> MedWatchLogic.cardFromJson(o)?.let { out[id] = it } }
        return out
    }

    fun cachedCard(c: Context, id: String): MedWatchLogic.Card? =
        cardMap(c).optJSONObject(id)?.let { MedWatchLogic.cardFromJson(it) }

    private fun saveCard(c: Context, id: String, card: MedWatchLogic.Card) {
        val map = cardMap(c)
        map.put(id, MedWatchLogic.cardToJson(card))
        while (map.length() > MAX_CARDS) {
            val oldest = map.keys().asSequence().minByOrNull { map.optJSONObject(it)?.optLong("at") ?: 0L } ?: break
            map.remove(oldest)
        }
        prefs(c).edit().putString("cards", map.toString()).apply()
    }

    class CardResult(val card: MedWatchLogic.Card?, val error: String)

    /** Khabar ka depth card. Pehle yaad rakha hua; force par naya. AI ko sirf fetch kiya hua text milta hai. */
    fun depthCard(c: Context, item: MedWatchLogic.Item, force: Boolean): CardResult {
        if (!force) cachedCard(c, item.id)?.let { return CardResult(it, "") }
        val key = SecureStore(c.getSharedPreferences("sahayak", Context.MODE_PRIVATE)).load()
        if (key.isEmpty()) return CardResult(null, "Pehle Sahayak ki settings me Gemini key daalo.")
        var abstract = ""
        if (item.id.startsWith("pm:")) {
            val g = get(MedWatchLogic.efetchUrl(item.id.removePrefix("pm:")))
            g.body?.let { abstract = MedWatchLogic.abstractFrom(it) }
            pause(PUBMED_GAP_MS)
        }
        val source = MedWatchLogic.sourceText(item, abstract)
        // AI calls ke beech gap, taaki free limit na khatam ho
        val wait = CARD_GAP_MS - (System.currentTimeMillis() - lastAi)
        if (wait > 0) pause(wait)
        val planner = Planner(GeminiLive.newClient(), key, 60L)
        val raw = planner.medCard(MedWatchLogic.CARD_RULES, source)
        lastAi = System.currentTimeMillis()
        if (raw == null) return CardResult(null, planner.lastError.ifEmpty { "AI se jawab nahi mila. Thodi der baad try karo." })
        val card = MedWatchLogic.parseCard(raw, source, if (abstract.isEmpty()) "title" else "abstract", System.currentTimeMillis())
            ?: return CardResult(null, "AI ka jawab samajh nahi aaya. Dobara try karo.")
        saveCard(c, item.id, card)
        return CardResult(card, "")
    }

    // ---------- Favourites (heart) ----------

    fun favs(c: Context): List<MedWatchLogic.Fav> =
        MedWatchLogic.decodeFavs(prefs(c).getString("favs", "[]").orEmpty())

    fun isFav(c: Context, id: String): Boolean = MedWatchLogic.isFav(favs(c), id)

    /** Dil dabaya: pehle se tha to hata, warna jod. Ab: dil bhara hua hai ya nahi. */
    @Synchronized
    fun toggleFav(c: Context, item: MedWatchLogic.Item): Boolean {
        val list = favs(c)
        return if (MedWatchLogic.isFav(list, item.id)) {
            prefs(c).edit().putString("favs", MedWatchLogic.encodeFavs(MedWatchLogic.withoutFav(list, item.id))).apply()
            false
        } else {
            prefs(c).edit().putString(
                "favs", MedWatchLogic.encodeFavs(MedWatchLogic.withFav(list, item, System.currentTimeMillis()))
            ).apply()
            true
        }
    }

    // ---------- Chhota summary (2-3 line) ----------

    private fun shortMap(c: Context): JSONObject = try {
        JSONObject(prefs(c).getString("shorts", "{}").orEmpty())
    } catch (e: JSONException) {
        JSONObject()
    }

    fun shortOf(c: Context, id: String): String = shortMap(c).optString(id)

    private fun saveShort(c: Context, id: String, text: String) {
        val map = shortMap(c)
        map.put(id, text)
        while (map.length() > MAX_SHORTS) {
            val first = map.keys().asSequence().firstOrNull() ?: break
            map.remove(first)
        }
        prefs(c).edit().putString("shorts", map.toString()).apply()
    }

    /** Khabar ka 2-3 line summary: pehle yaad rakha hua, warna source text se AI. Fail ho to khaali. */
    fun summary(c: Context, item: MedWatchLogic.Item): String {
        shortOf(c, item.id).takeIf { it.isNotBlank() }?.let { return it }
        val key = SecureStore(c.getSharedPreferences("sahayak", Context.MODE_PRIVATE)).load()
        if (key.isEmpty()) return ""
        var abstract = ""
        if (item.id.startsWith("pm:")) {
            val g = get(MedWatchLogic.efetchUrl(item.id.removePrefix("pm:")))
            g.body?.let { abstract = MedWatchLogic.abstractFrom(it) }
            pause(PUBMED_GAP_MS)
        }
        val source = MedWatchLogic.sourceText(item, abstract)
        val wait = CARD_GAP_MS - (System.currentTimeMillis() - lastAi)
        if (wait > 0) pause(wait)
        val planner = Planner(GeminiLive.newClient(), key, 60L)
        val raw = planner.medCard(MedWatchLogic.SHORT_RULES, source)
        lastAi = System.currentTimeMillis()
        if (raw == null) return ""
        val text = MedWatchLogic.parseShort(raw, source)
        if (text.isNotBlank()) saveShort(c, item.id, text)
        return text
    }

    // ---------- Khud khoj, alert, digest ----------

    fun autoOn(c: Context) = prefs(c).getBoolean("auto", false)
    fun digestOn(c: Context) = prefs(c).getBoolean("digest", false)

    private fun alerted(c: Context): Set<String> = prefs(c).getStringSet("alerted", null)?.toSet() ?: emptySet()

    private fun pending(c: Context, action: String, code: Int) = PendingIntent.getBroadcast(
        c, code, Intent(c, WorkReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun arm(c: Context, action: String, code: Int, at: Long) {
        val manager = c.getSystemService(AlarmManager::class.java)
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S || manager.canScheduleExactAlarms()) {
            val show = PendingIntent.getActivity(c, code, Intent(c, MedWatchActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pending(c, action, code))
        } else {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(c, action, code))
        }
    }

    private fun cancel(c: Context, action: String, code: Int) {
        c.getSystemService(AlarmManager::class.java).cancel(pending(c, action, code))
    }

    private fun armAuto(c: Context) =
        arm(c, ACTION_AUTO, CODE_AUTO, System.currentTimeMillis() + MedWatchLogic.AUTO_HOURS * 3_600_000L)

    private fun armDigest(c: Context) =
        arm(c, ACTION_DIGEST, CODE_DIGEST, MedWatchLogic.nextDigestAt(System.currentTimeMillis(), MedWatchLogic.DIGEST_HOUR, TimeZone.getDefault()))

    fun setAuto(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("auto", on).apply()
        if (on) armAuto(c) else cancel(c, ACTION_AUTO, CODE_AUTO)
    }

    fun setDigest(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("digest", on).apply()
        if (on) armDigest(c) else cancel(c, ACTION_DIGEST, CODE_DIGEST)
    }

    /** Phone chalu hone par alarm dobara. */
    fun rearm(c: Context) {
        if (autoOn(c)) armAuto(c)
        if (digestOn(c)) armDigest(c)
    }

    /** Alarm se: nayi khoj, phir sirf bahut zaroori naye par alert. Ek hi alert dobara nahi. */
    fun runAuto(c: Context) {
        if (!autoOn(c)) return
        armAuto(c)
        if (refresh(c) == null) return
        val now = System.currentTimeMillis()
        val done = alerted(c)
        val list = MedWatchLogic.alertable(items(c), done, now)
        if (list.isEmpty()) return
        // Ek hi khabar ho to notification par tap se seedha uska depth card khule
        prefs(c).edit().putString("open_id", if (list.size == 1) list[0].id else "").apply()
        val body = if (list.size == 1) list[0].title else MedWatchLogic.digestText(list)
        Watcher.alertNow(
            c, NOTE_ALERT, "🩺 " + (if (list.size == 1) "Zaroori medical khabar" else "${list.size} zaroori medical khabrein"),
            body.take(300), list[0].link.takeIf { list.size == 1 }.orEmpty(),
            if (list.size == 1) MedWatchDetailActivity::class.java else MedWatchActivity::class.java
        )
        val keep = (list.map { it.id } + done).take(MAX_ALERTED).toSet()
        prefs(c).edit().putStringSet("alerted", keep).apply()
    }

    /** Roz subah: top 5 ka digest. Khoj pehle karta hai taaki taaza ho. */
    fun runDigest(c: Context) {
        if (!digestOn(c)) return
        armDigest(c)
        refresh(c)
        val top = MedWatchLogic.digest(items(c), System.currentTimeMillis())
        if (top.isEmpty()) return
        Watcher.alertNow(c, NOTE_DIGEST, "🩺 Aaj ki Medical Watch: top ${top.size}", MedWatchLogic.digestText(top), "", MedWatchActivity::class.java)
    }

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
