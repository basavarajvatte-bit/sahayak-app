package com.sahayak.app

import android.content.Context
import android.util.Base64
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Logon aur jagahon ki list, phone par. */
object PeopleBook {
    private const val PREFS = "sahayak_people"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun store(c: Context) = SecureStore(prefs(c), "github_token_sealed")

    @Synchronized
    fun all(c: Context): List<PeopleLogic.Entry> = PeopleLogic.decode(prefs(c).getString("entries", "[]").orEmpty())

    @Synchronized
    fun save(c: Context, list: List<PeopleLogic.Entry>) {
        prefs(c).edit().putString("entries", PeopleLogic.encode(list)).apply()
    }

    @Synchronized
    fun put(c: Context, entry: PeopleLogic.Entry) {
        save(c, all(c).filter { it.id != entry.id } + entry)
    }

    fun token(c: Context): String = store(c).load()

    fun saveToken(c: Context, token: String) = store(c).save(token.trim())

    fun hasToken(c: Context) = token(c).isNotEmpty()

    fun lastSync(c: Context): Long = prefs(c).getLong("last_sync", 0L)

    fun markSynced(c: Context) = prefs(c).edit().putLong("last_sync", System.currentTimeMillis()).apply()
}

/**
 * List ko aapke apne GitHub account ki private repo "sahayak-data" mein rakhta hai
 * (people-places.json aur padhne layak people-places.md). Token sirf phone par, Keystore se locked.
 */
object PeopleSync {
    private const val API = "https://api.github.com"
    private const val REPO = "sahayak-data"
    private const val JSON_FILE = "people-places.json"
    private const val MD_FILE = "people-places.md"
    private val worker = Executors.newSingleThreadExecutor()

    class Result(val ok: Boolean, val message: String)

    private class Remote(val sha: String, val text: String)

    /** Peeche ke dhaage par chalta hai; done bhi usi dhaage se bulta hai (screen badalne ke liye runOnUiThread lagao). */
    fun sync(context: Context, done: (Result) -> Unit) {
        val c = context.applicationContext
        worker.execute {
            val result = try {
                doSync(c)
            } catch (e: IOException) {
                Result(false, "Internet nahi mila: " + (e.message ?: ""))
            } catch (e: JSONException) {
                Result(false, "GitHub ka jawab samajh nahi aaya")
            } catch (e: RuntimeException) {
                Result(false, e.message ?: "Kuch gadbad hui")
            }
            done(result)
        }
    }

    private fun doSync(c: Context): Result {
        val token = PeopleBook.token(c)
        if (token.isEmpty()) return Result(false, "Pehle online setup karo (GitHub token).")
        val (userCode, userBody) = call(token, "GET", "$API/user", null)
        if (userCode == 401) return Result(false, "Token galat hai ya expire ho gaya. Naya token daalo.")
        if (userCode != 200) return Result(false, "GitHub error $userCode")
        val repoUrl = "$API/repos/" + JSONObject(userBody).getString("login") + "/" + REPO
        val (repoCode, _) = call(token, "GET", repoUrl, null)
        if (repoCode == 404) {
            val body = JSONObject().put("name", REPO).put("private", true).put("auto_init", true)
                .put("description", "Sahayak: people and places").toString()
            val (made, _) = call(token, "POST", "$API/user/repos", body)
            if (made != 201) return Result(false, "Repo nahi ban saki ($made). Token mein 'repo' permission chahiye.")
        } else if (repoCode != 200) {
            return Result(false, "GitHub error $repoCode")
        }

        var merged = PeopleBook.all(c)
        var saved = false
        for (attempt in 0..2) {
            val remote = read(token, repoUrl, JSON_FILE)
            merged = PeopleLogic.merge(PeopleBook.all(c), remote?.let { PeopleLogic.decode(it.text) }.orEmpty())
            val code = write(token, repoUrl, JSON_FILE, PeopleLogic.encode(merged), remote?.sha, "Sahayak: update people and places")
            if (code == 200 || code == 201) {
                saved = true
                break
            }
            // 409/422: beech mein doosre phone ne badla; dobara padh kar jodo
            if (code != 409 && code != 422) return Result(false, "Save nahi hua (GitHub error $code)")
        }
        if (!saved) return Result(false, "Doosre phone ke saath takrao hua, thodi der baad dobara try karo.")
        PeopleBook.save(c, PeopleLogic.merge(PeopleBook.all(c), merged))

        // Padhne layak page: na ho paye to bhi asli list save ho chuki hai
        val page = read(token, repoUrl, MD_FILE)
        write(token, repoUrl, MD_FILE, PeopleLogic.markdown(merged), page?.sha, "Sahayak: update readable page")
        PeopleBook.markSynced(c)
        val shown = PeopleLogic.visible(merged, null, "")
        val people = shown.count { it.kind == PeopleLogic.PERSON }
        return Result(true, "Online save ho gaya: $people log, " + (shown.size - people) + " jagah")
    }

    private fun read(token: String, repoUrl: String, path: String): Remote? {
        val (code, body) = call(token, "GET", "$repoUrl/contents/$path", null)
        if (code == 404) return null
        if (code != 200) throw IOException("GitHub error $code")
        val o = JSONObject(body)
        val text = String(Base64.decode(o.getString("content"), Base64.DEFAULT), Charsets.UTF_8)
        return Remote(o.getString("sha"), text)
    }

    private fun write(token: String, repoUrl: String, path: String, text: String, sha: String?, message: String): Int {
        val body = JSONObject().put("message", message)
            .put("content", Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
        if (sha != null) body.put("sha", sha)
        return call(token, "PUT", "$repoUrl/contents/$path", body.toString()).first
    }

    private fun call(token: String, method: String, url: String, body: String?): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "sahayak-app")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            return Pair(code, text)
        } finally {
            conn.disconnect()
        }
    }
}
