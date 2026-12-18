package com.sahayak.app

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Medical Watch: nayi guidelines, dawai approvals, bade trials, safety alerts. Feed + Watchlist. */
class MedWatchActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val time = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)

    private lateinit var feedBox: LinearLayout
    private lateinit var watchBox: LinearLayout
    private lateinit var weekBox: LinearLayout
    private lateinit var savedBox: LinearLayout
    private lateinit var weekList: LinearLayout
    private lateinit var savedList: LinearLayout
    private lateinit var favBox: LinearLayout
    private lateinit var favList: LinearLayout
    private lateinit var savedSearch: EditText
    private var tab = 0
    private lateinit var statusView: TextView
    private lateinit var sourcesView: TextView
    private lateinit var refreshBtn: Button
    private lateinit var tagRow: LinearLayout
    private lateinit var specRow: LinearLayout
    private lateinit var listBox: LinearLayout
    private lateinit var topicList: LinearLayout
    private lateinit var topicInput: EditText

    private var filter = MedWatchLogic.F_ALL
    private val triedShorts = HashSet<String>()
    private var summarizing = false
    private var spec = ""

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(words: String, size: Float, bold: Boolean = false, color: Int = 0xFF1D2433.toInt()) = TextView(this).apply {
        text = words
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(6), 0, dp(4))
    }

    private fun button(words: String, action: () -> Unit) = Button(this).apply {
        text = words
        isAllCaps = false
        setOnClickListener { action() }
    }

    /** Chhota gola (filter chip). Chuna hua neela, baaki halka. */
    private fun chip(words: String, on: Boolean, action: () -> Unit) = TextView(this).apply {
        text = words
        textSize = 14f
        setTextColor(if (on) 0xFFFFFFFF.toInt() else 0xFF1D2433.toInt())
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(if (on) 0xFF1565C0.toInt() else 0xFFE8EEF7.toInt())
        }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = dp(8)
        }
        setOnClickListener { action() }
    }

    private fun row(content: LinearLayout) = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(content)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        scroll.addView(page)
        setContentView(scroll)

        page.addView(text("🩺 Medical Watch", 24f, true))
        page.addView(text("Nayi guidelines, dawai ki approval, bade trials aur safety alerts, ek jagah. Sirf padhai ke liye.", 14f, false, 0xFF55607A.toInt()))

        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val half = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        tabs.addView(tabButton("📰 Feed") { show(0) }, half)
        tabs.addView(tabButton("🏆 Hafta") { show(1) }, half)
        tabs.addView(tabButton("❤️ Fav") { show(4) }, half)
        tabs.addView(tabButton("🔖 Saved") { show(2) }, half)
        tabs.addView(tabButton("⭐ Watch") { show(3) }, half)
        page.addView(tabs)

        feedBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        watchBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        weekBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        savedBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        favBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(feedBox)
        page.addView(weekBox)
        page.addView(savedBox)
        page.addView(favBox)
        page.addView(watchBox)
        buildFeed()
        buildWeek()
        buildSaved()
        buildFavs()
        buildWatch()
        show(0)
        if (MedWatch.lastRun(this) == 0L && !MedWatch.running) startRefresh()
    }

    override fun onResume() {
        super.onResume()
        showTab()
    }

    override fun onDestroy() {
        super.onDestroy()
        worker.shutdown()
    }

    private fun tabButton(words: String, action: () -> Unit) = button(words, action).apply {
        textSize = 12f
        setPadding(dp(2), 0, dp(2), 0)
    }

    private fun show(which: Int) {
        tab = which
        showTab()
    }

    private fun showTab() {
        feedBox.visibility = if (tab == 0) View.VISIBLE else View.GONE
        weekBox.visibility = if (tab == 1) View.VISIBLE else View.GONE
        savedBox.visibility = if (tab == 2) View.VISIBLE else View.GONE
        favBox.visibility = if (tab == 4) View.VISIBLE else View.GONE
        watchBox.visibility = if (tab == 3) View.VISIBLE else View.GONE
        when (tab) {
            0 -> render()
            1 -> renderWeek()
            2 -> renderSaved()
            4 -> renderFavs()
            else -> renderTopics()
        }
    }

    private fun copyText(words: String) {
        val clip = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clip.setPrimaryClip(ClipData.newPlainText("Medical Watch", words))
        Toast.makeText(this, "Copy ho gaya", Toast.LENGTH_SHORT).show()
    }

    // ---------- Is hafte ke top 5 ----------

    private fun buildWeek() {
        weekBox.addView(text("🏆 Is hafte ke 5 sabse bade badlav", 18f, true))
        weekBox.addView(text("Pichhle 7 din ki khabrein, evidence score se. Kisi par tap karo to uska aasan card khulega.", 13f, false, 0xFF55607A.toInt()))
        weekBox.addView(button("📋 Ye list copy karo") {
            val now = System.currentTimeMillis()
            val top = MedWatchLogic.weekly(MedWatch.items(this), now)
            if (top.isNotEmpty()) copyText(MedWatchLogic.weeklyText(top, now))
        })
        weekList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        weekBox.addView(weekList)
    }

    private fun renderWeek() {
        if (!::weekList.isInitialized) return
        val now = System.currentTimeMillis()
        val top = MedWatchLogic.weekly(MedWatch.items(this), now)
        weekList.removeAllViews()
        if (top.isEmpty()) weekList.addView(text("Abhi kuch nahi. '📰 Feed' me '🔄 Abhi naya dhoondo' dabao.", 15f))
        val cards = MedWatch.cards(this)
        top.forEachIndexed { n, i ->
            weekList.addView(text("#${n + 1}", 14f, true, 0xFF2D4A8A.toInt()))
            weekList.addView(card(i, now, MedWatchLogic.examOf(cards[i.id])))
        }
    }

    // ---------- Saved ----------

    private fun buildSaved() {
        savedBox.addView(text("🔖 Saved khabrein", 18f, true))
        savedSearch = EditText(this).apply {
            hint = "Saved me khojo (naam, note, bimari)"
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            textSize = 16f
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) = renderSaved()
            })
        }
        savedBox.addView(savedSearch)
        savedBox.addView(button("📝 Exam pointers copy karo") {
            val text = MedWatchLogic.examList(MedWatchLogic.searchSaved(MedWatch.saved(this), ""), MedWatch.cards(this))
            if (text.isEmpty()) {
                Toast.makeText(this, "Abhi koi exam pointer nahi. Saved khabar ka card kholo, wahan banta hai.", Toast.LENGTH_LONG).show()
            } else {
                copyText(text)
            }
        })
        savedList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        savedBox.addView(savedList)
    }

    private fun renderSaved() {
        if (!::savedList.isInitialized) return
        val now = System.currentTimeMillis()
        val all = MedWatch.saved(this)
        val shown = MedWatchLogic.searchSaved(all, savedSearch.text.toString())
        val cards = MedWatch.cards(this)
        savedList.removeAllViews()
        if (shown.isEmpty()) {
            savedList.addView(text(if (all.isEmpty()) "Abhi kuch save nahi. Kisi khabar ke card me '🔖 Save karo' dabao." else "Kuch nahi mila.", 15f))
        }
        for (s in shown) {
            val box = card(s.item, now, MedWatchLogic.examOf(cards[s.item.id]))
            if (s.note.isNotBlank()) box.addView(text("📝 " + s.note, 14f))
            savedList.addView(box)
        }
        ensureSummaries(shown.map { it.item })
    }

    // ---------- Favourites (heart) ----------

    private fun buildFavs() {
        favBox.addView(text("❤️ Favourites", 18f, true))
        favBox.addView(text("Dil wali khabrein, sabse nayi upar. Dil dobara dabao to hat jaayegi.", 13f, false, 0xFF55607A.toInt()))
        favList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        favBox.addView(favList)
    }

    private fun renderFavs() {
        if (!::favList.isInitialized) return
        val now = System.currentTimeMillis()
        val list = MedWatchLogic.favsNewest(MedWatch.favs(this))
        val cards = MedWatch.cards(this)
        favList.removeAllViews()
        if (list.isEmpty()) {
            favList.addView(text("Abhi koi favourite news nahi", 15f))
            return
        }
        for (f in list) favList.addView(card(f.item, now, MedWatchLogic.examOf(cards[f.item.id])))
        ensureSummaries(list.map { it.item })
    }

    // ---------- Feed ----------

    private fun buildFeed() {
        refreshBtn = button("🔄 Abhi naya dhoondo") { startRefresh() }
        feedBox.addView(refreshBtn)
        statusView = text("", 13f, false, 0xFF55607A.toInt())
        feedBox.addView(statusView)
        sourcesView = text("", 12f, false, 0xFF55607A.toInt())
        feedBox.addView(sourcesView)
        tagRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        specRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        feedBox.addView(row(tagRow))
        feedBox.addView(View(this), LinearLayout.LayoutParams(1, dp(8)))
        feedBox.addView(row(specRow))
        feedBox.addView(button("✔ Sab dekha hua maan lo") {
            MedWatch.markAllSeen(this)
            render()
        })
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        feedBox.addView(listBox)
    }

    private fun startRefresh() {
        if (MedWatch.running) {
            Toast.makeText(this, "Dhoondh raha hoon, thoda ruko", Toast.LENGTH_SHORT).show()
            return
        }
        refreshBtn.isEnabled = false
        refreshBtn.text = "⏳ Dhoondh raha hoon… app khula rakho"
        worker.execute {
            val report = MedWatch.refresh(applicationContext)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                render()
                if (report != null) Toast.makeText(this, "${report.added} nayi khabar mili", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun render() {
        if (!::listBox.isInitialized) return
        val now = System.currentTimeMillis()
        val all = MedWatch.items(this)
        val fresh = all.count { !it.seen }
        val last = MedWatch.lastRun(this)

        refreshBtn.isEnabled = !MedWatch.running
        refreshBtn.text = if (MedWatch.running) "⏳ Dhoondh raha hoon… app khula rakho" else "🔄 Abhi naya dhoondo"
        statusView.text = (if (last == 0L) "Abhi tak kuch nahi dhoondha." else "Aakhri baar: ${time.format(Date(last))}") +
            " · ${all.size} khabar · $fresh naye"
        sourcesView.text = MedWatch.lastLines(this).joinToString("\n")

        tagRow.removeAllViews()
        tagRow.addView(chip("Sab", filter == MedWatchLogic.F_ALL) { filter = MedWatchLogic.F_ALL; render() })
        tagRow.addView(chip("🆕 Naya ($fresh)", filter == MedWatchLogic.F_NEW) { filter = MedWatchLogic.F_NEW; render() })
        tagRow.addView(chip("⭐ Mere topic", filter == MedWatchLogic.F_MINE) { filter = MedWatchLogic.F_MINE; render() })
        for (t in MedWatchLogic.TAGS) {
            if (all.any { t in it.tags }) tagRow.addView(chip(t, filter == t) { filter = t; render() })
        }

        specRow.removeAllViews()
        specRow.addView(chip("Saare vishay", spec.isEmpty()) { spec = ""; render() })
        for (s in MedWatchLogic.SPECIALTY_NAMES) {
            if (all.any { s in it.specialties }) specRow.addView(chip(s, spec == s) { spec = if (spec == s) "" else s; render() })
        }

        val shown = MedWatchLogic.feed(all, now, filter, spec)
        listBox.removeAllViews()
        if (shown.isEmpty()) {
            listBox.addView(
                text(
                    if (all.isEmpty()) "Abhi koi khabar nahi. '🔄 Abhi naya dhoondo' dabao." else "Is filter me kuch nahi mila. 'Sab' dabao.",
                    15f
                )
            )
        }
        val cards = MedWatch.cards(this)
        shown.take(MAX_SHOWN).forEach { listBox.addView(card(it, now, MedWatchLogic.examOf(cards[it.id]))) }
        ensureSummaries(shown.take(MAX_SHOWN))
        if (shown.size > MAX_SHOWN) listBox.addView(text("Upar ki $MAX_SHOWN dikhayi. Filter lagao to aur milengi.", 13f, false, 0xFF55607A.toInt()))
    }

    /** Jis khabar ka summary nahi hai, uske liye background me banata hai (ek baar me 5, har khabar ek hi baar). */
    private fun ensureSummaries(items: List<MedWatchLogic.Item>) {
        if (summarizing) return
        val need = items.filter { MedWatch.shortOf(this, it.id).isBlank() && it.id !in triedShorts }.take(SUMMARIES_PER_PASS)
        if (need.isEmpty()) return
        summarizing = true
        need.forEach { triedShorts += it.id }
        val app = applicationContext
        worker.execute {
            for (i in need) MedWatch.summary(app, i)
            runOnUiThread {
                summarizing = false
                if (!isDestroyed) showTab()
            }
        }
    }

    private fun card(i: MedWatchLogic.Item, now: Long, exam: String = "") = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(if (i.seen) 0xFFF4F6FA.toInt() else 0xFFFFFFFF.toInt())
            setStroke(dp(1), if (i.seen) 0xFFE0E5EE.toInt() else 0xFF9DB7E0.toInt())
        }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        }
        val head = LinearLayout(this@MedWatchActivity).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(
            text((if (i.seen) "" else "🆕 ") + i.title, 16f, !i.seen),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        val fav = MedWatch.isFav(this@MedWatchActivity, i.id)
        head.addView(TextView(this@MedWatchActivity).apply {
            text = if (fav) "♥" else "♡"
            textSize = 26f
            setTextColor(if (fav) 0xFFE53935.toInt() else 0xFF9AA4B5.toInt())
            setPadding(dp(12), 0, 0, 0)
            setOnClickListener {
                val on = MedWatch.toggleFav(this@MedWatchActivity, i)
                Toast.makeText(
                    this@MedWatchActivity,
                    if (on) "❤️ Favourites me jod diya" else "Favourites se hata diya",
                    Toast.LENGTH_SHORT
                ).show()
                showTab()
            }
        })
        addView(head)
        val short = MedWatch.shortOf(this@MedWatchActivity, i.id)
        addView(
            text(
                if (short.isBlank()) "⏳ Summary ban rahi hai…" else short,
                14f, false, 0xFF3B4557.toInt()
            )
        )
        val level = MedWatchLogic.level(i.score)
        if (level.isNotEmpty()) addView(text(level, 12f, true, if (i.score >= MedWatchLogic.ALERT_SCORE) 0xFFC62828.toInt() else 0xFFEF6C00.toInt()))
        val tags = i.tags.joinToString(" · ")
        val sp = i.specialties.take(2).joinToString(", ")
        val meta = listOf(tags, sp, i.source, MedWatchLogic.ago(i.date, now)).filter { it.isNotEmpty() }.joinToString(" | ")
        addView(text(meta, 12f, false, 0xFF55607A.toInt()))
        if (exam.isNotEmpty()) addView(text("📝 " + exam, 13f, false, 0xFF2D4A8A.toInt()))
        setOnClickListener { openItem(i) }
    }

    private fun openItem(i: MedWatchLogic.Item) {
        MedWatch.markSeen(this, i.id)
        startActivity(Intent(this, MedWatchDetailActivity::class.java).putExtra("id", i.id))
    }

    // ---------- Watchlist ----------

    private fun buildWatch() {
        watchBox.addView(text("Khud khabar", 17f, true))
        watchBox.addView(CheckBox(this).apply {
            text = "Har ${MedWatchLogic.AUTO_HOURS} ghante khud dhoondo, bahut zaroori par alert do"
            textSize = 15f
            isChecked = MedWatch.autoOn(this@MedWatchActivity)
            setOnCheckedChangeListener { _, on -> MedWatch.setAuto(this@MedWatchActivity, on) }
        })
        watchBox.addView(CheckBox(this).apply {
            text = "Roz subah ${MedWatchLogic.DIGEST_HOUR} baje aaj ki top ${MedWatchLogic.DIGEST_COUNT} khabrein"
            textSize = 15f
            isChecked = MedWatch.digestOn(this@MedWatchActivity)
            setOnCheckedChangeListener { _, on -> MedWatch.setDigest(this@MedWatchActivity, on) }
        })
        watchBox.addView(text("🔴 Bahut zaroori = guideline, safety warning, meta-analysis jaisi pakki khabar. Same khabar ka alert dobara nahi aata.", 12f, false, 0xFF55607A.toInt()))
        watchBox.addView(text("Kin vishayon par nazar rakhni hai?", 17f, true))
        watchBox.addView(text("Jo tick hain, unka naya research milta rahega. Khoj ke liye '📰 Feed' me '🔄 Abhi naya dhoondo' dabao.", 13f, false, 0xFF55607A.toInt()))
        val on = MedWatch.specialtiesOn(this)
        for (name in MedWatchLogic.SPECIALTY_NAMES) {
            watchBox.addView(CheckBox(this).apply {
                text = name
                textSize = 16f
                isChecked = name in on
                setOnCheckedChangeListener { _, checked -> MedWatch.setSpecialty(this@MedWatchActivity, name, checked) }
            })
        }

        watchBox.addView(text("Apna topic (dawai ya bimari)", 17f, true))
        watchBox.addView(text("Jaise: semaglutide, dengue, sepsis. Iski nayi guideline, trial aur khabar alag se dhoondhi jayegi.", 13f, false, 0xFF55607A.toInt()))
        topicInput = EditText(this).apply {
            hint = "Dawai ya bimari ka naam"
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            textSize = 16f
        }
        watchBox.addView(topicInput)
        watchBox.addView(button("➕ Topic jodo") { addTopic() })
        topicList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        watchBox.addView(topicList)
    }

    private fun addTopic() {
        val problem = MedWatch.addTopic(this, topicInput.text.toString())
        if (problem.isNotEmpty()) {
            Toast.makeText(this, problem, Toast.LENGTH_LONG).show()
            return
        }
        topicInput.setText("")
        Toast.makeText(this, "Jud gaya. Ab '📰 Feed' me '🔄 Abhi naya dhoondo' dabao.", Toast.LENGTH_LONG).show()
        renderTopics()
    }

    private fun renderTopics() {
        if (!::topicList.isInitialized) return
        topicList.removeAllViews()
        val list = MedWatch.topics(this)
        if (list.isEmpty()) topicList.addView(text("Abhi koi topic nahi.", 14f, false, 0xFF55607A.toInt()))
        for (t in list) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            r.addView(text("⭐ $t", 16f), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(button("✖ Hatao") {
                MedWatch.removeTopic(this, t)
                renderTopics()
            })
            topicList.addView(r)
        }
    }

    companion object {
        private const val MAX_SHOWN = 60
        private const val SUMMARIES_PER_PASS = 5
    }
}
