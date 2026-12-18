package com.sahayak.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ek khabar ka depth card: aasan Hinglish me, sirf source ke text se. Aankda source me na mile to hata diya jaata hai. */
class MedWatchDetailActivity : Activity() {
    private lateinit var body: LinearLayout
    private lateinit var status: TextView
    private lateinit var again: Button
    private lateinit var saveBtn: Button
    private var item: MedWatchLogic.Item? = null
    private val time = SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)
    private val day = SimpleDateFormat("d MMM yyyy", Locale.ENGLISH)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(words: String, size: Float, bold: Boolean = false, color: Int = 0xFF1D2433.toInt()) = TextView(this).apply {
        text = words
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(3), 0, dp(3))
    }

    private fun button(words: String, action: () -> Unit) = Button(this).apply {
        text = words
        isAllCaps = false
        textSize = 16f
        setOnClickListener { action() }
    }

    private fun cardBox() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(0xFFFFFFFF.toInt())
            setStroke(dp(1), 0xFFD5DCEA.toInt())
        }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra("id").orEmpty().ifEmpty { MedWatch.takeOpenId(this) }
        val found = if (id.isEmpty()) null else MedWatch.item(this, id)
        if (found == null) {
            // Khabar nahi mili (purani ho kar hat gayi): seedha feed khol do
            startActivity(Intent(this, MedWatchActivity::class.java))
            finish()
            return
        }
        item = found
        MedWatch.markSeen(this, found.id)

        val scroll = ScrollView(this)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(28))
        }
        scroll.addView(page)
        setContentView(scroll)

        page.addView(text("🩺 " + found.title, 19f, true))
        val level = MedWatchLogic.level(found.score)
        if (level.isNotEmpty()) page.addView(text(level, 13f, true, if (found.score >= MedWatchLogic.ALERT_SCORE) 0xFFC62828.toInt() else 0xFFEF6C00.toInt()))
        val meta = listOf(found.tags.joinToString(" · "), found.source, if (found.date > 0) "Published: " + day.format(Date(found.date)) else "")
            .filter { it.isNotEmpty() }.joinToString("\n")
        page.addView(text(meta, 13f, false, 0xFF55607A.toInt()))
        page.addView(button("🔗 Original source kholo") {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(found.link)))
            } catch (e: Exception) {
                Toast.makeText(this, "Link nahi khul paya", Toast.LENGTH_SHORT).show()
            }
        })
        saveBtn = button("") { toggleSave() }
        page.addView(saveBtn)
        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val third = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        tools.addView(button("📝 Note") { editNote() }.apply { textSize = 14f }, third)
        tools.addView(button("📋 Copy") { copyAll() }.apply { textSize = 14f }, third)
        tools.addView(button("📤 Share") { shareAll() }.apply { textSize = 14f }, third)
        page.addView(tools)
        refreshSave()
        status = text("", 13f, false, 0xFF55607A.toInt())
        page.addView(status)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(body)
        again = button("🔄 Dobara banao") { load(true) }
        page.addView(again)
        page.addView(text(MedWatchLogic.DISCLAIMER, 13f, true, 0xFFC62828.toInt()))
        load(false)
    }

    private fun refreshSave() {
        val f = item ?: return
        saveBtn.text = if (MedWatch.savedNote(this, f.id) != null) "✅ Saved hai (hatane ke liye dabao)" else "🔖 Save karo"
    }

    private fun toggleSave() {
        val f = item ?: return
        if (MedWatch.savedNote(this, f.id) != null) MedWatch.unsave(this, f.id) else MedWatch.save(this, f, "")
        refreshSave()
    }

    private fun editNote() {
        val f = item ?: return
        val input = EditText(this).apply {
            hint = "Apna note (jaise: OPD me yaad rakhna)"
            setText(MedWatch.savedNote(this@MedWatchDetailActivity, f.id).orEmpty())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
        }
        AlertDialog.Builder(this)
            .setTitle("Mera note")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                MedWatch.save(this, f, input.text.toString())
                refreshSave()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun everything(): String {
        val f = item ?: return ""
        return MedWatchLogic.shareText(f, MedWatch.savedNote(this, f.id).orEmpty(), MedWatch.cachedCard(this, f.id))
    }

    private fun copyAll() {
        val clip = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clip.setPrimaryClip(ClipData.newPlainText("Medical Watch", everything()))
        Toast.makeText(this, "Copy ho gaya", Toast.LENGTH_SHORT).show()
    }

    private fun shareAll() {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, everything()), "Bhejo"))
    }

    private fun load(force: Boolean) {
        val found = item ?: return
        status.text = "⏳ Aasan bhasha me taiyar ho raha hai. Thoda ruko, app khula rakho."
        again.isEnabled = false
        val app = applicationContext
        Thread {
            val result = try {
                MedWatch.depthCard(app, found, force)
            } catch (e: RuntimeException) {
                MedWatch.CardResult(null, "Kuch gadbad hui. Dobara try karo.")
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                show(result)
            }
        }.start()
    }

    private fun show(result: MedWatch.CardResult) {
        again.isEnabled = true
        body.removeAllViews()
        val card = result.card
        if (card == null) {
            status.text = "❌ " + result.error
            return
        }
        val basis = if (card.basis == "abstract") "Abstract padha gaya" else "Sirf headline mili, isliye kai khane 'pata nahi' honge"
        status.text = basis + (if (card.removed > 0) ". ${card.removed} vakya hata diye kyunki unke aankde source me nahi mile." else "") +
            "\nLast checked: " + time.format(Date(card.at))
        val titles = listOf(
            "new" to "🆕 Kya naya hai",
            "change" to "🔁 Pehle kya tha, ab kya badla",
            "evidence" to "🔬 Evidence",
            "practice" to "🏥 Ward / OPD me kya farak padega",
            "india" to "🇮🇳 India me",
            "exam" to "📝 Exam pointer"
        )
        for ((key, title) in titles) {
            val box = cardBox()
            box.addView(text(title, 15f, true, 0xFF2D4A8A.toInt()))
            val words = card.fields[key].orEmpty().ifEmpty { MedWatchLogic.UNKNOWN }
            box.addView(text(words, 16f, false, if (words == MedWatchLogic.UNKNOWN) 0xFF8A93A6.toInt() else 0xFF1D2433.toInt()))
            body.addView(box)
        }
    }
}
