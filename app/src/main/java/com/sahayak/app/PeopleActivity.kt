package com.sahayak.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Jin logon se mile aur jin jagahon par gaye: phone par save, aur GitHub (private repo) par online. */
class PeopleActivity : Activity() {
    private lateinit var listBox: LinearLayout
    private lateinit var status: TextView
    private lateinit var search: EditText
    private var kind: String? = null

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
        textSize = 15f
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun row(vararg views: android.view.View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { addView(it) }
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = GradientDrawable().apply {
            setColor(0xFFFFFFFF.toInt())
            cornerRadius = dp(14).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(40))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(0xFFF4F1FB.toInt())
            isFillViewport = true
            addView(page)
        })
        page.addView(text("📒 People & Places", 24f, bold = true))
        status = text("", 13f, color = 0xFF5A6275.toInt())
        page.addView(status)
        page.addView(row(
            button("➕ Person") { form(PeopleLogic.PERSON, null) },
            button("➕ Place") { form(PeopleLogic.PLACE, null) }
        ))
        page.addView(row(
            button("All") { kind = null; render() },
            button("People") { kind = PeopleLogic.PERSON; render() },
            button("Places") { kind = PeopleLogic.PLACE; render() }
        ))
        search = EditText(this).apply {
            hint = "Search name, place or note"
            setSingleLine()
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) = render()
            })
        }
        page.addView(search)
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(listBox)
        page.addView(text("Online (GitHub)", 17f, bold = true))
        page.addView(row(
            button("🔄 Sync now") { sync() },
            button("🔑 Online setup") { setup() }
        ))
        render()
        if (PeopleBook.hasToken(this)) sync()
    }

    private fun render() {
        listBox.removeAllViews()
        val items = PeopleLogic.visible(PeopleBook.all(this), kind, search.text.toString())
        if (items.isEmpty()) {
            listBox.addView(text("Abhi kuch nahi. Upar ➕ dabake jodo.", 15f, color = 0xFF5A6275.toInt()))
        }
        for (e in items) {
            val box = card()
            val icon = if (e.kind == PeopleLogic.PERSON) "👤 " else "📍 "
            box.addView(text(icon + e.name, 18f, bold = true))
            val line = listOf(e.spot, PeopleLogic.dayText(e.at)).filter { it.isNotBlank() }.joinToString(" · ")
            box.addView(text(line, 13f, color = 0xFF5A6275.toInt()))
            if (e.note.isNotBlank()) box.addView(text(e.note, 15f))
            box.setOnClickListener { form(e.kind, e) }
            listBox.addView(box)
        }
        val last = PeopleBook.lastSync(this)
        status.text = when {
            !PeopleBook.hasToken(this) -> "Sirf phone par save hai. Online ke liye 🔑 Online setup dabao."
            last == 0L -> "Online setup ho gaya. Abhi sync nahi hua."
            else -> "Aakhri online save: " + PeopleLogic.dayText(last)
        }
    }

    /** Naya jodo ya purana badlo. */
    private fun form(entryKind: String, old: PeopleLogic.Entry?) {
        val person = entryKind == PeopleLogic.PERSON
        val name = EditText(this).apply { hint = if (person) "Name" else "Place name"; setText(old?.name.orEmpty()); setSingleLine() }
        val spot = EditText(this).apply { hint = if (person) "Kahan mile" else "Address / area"; setText(old?.spot.orEmpty()); setSingleLine() }
        val note = EditText(this).apply {
            hint = "Note (kaam, number, yaad rakhne wali baat)"
            setText(old?.note.orEmpty())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(name)
            addView(spot)
            addView(note)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (old == null) (if (person) "New person" else "New place") else "Edit")
            .setView(body)
            .setPositiveButton("Save") { _, _ ->
                val now = System.currentTimeMillis()
                if (name.text.toString().isNotBlank()) {
                    val entry = if (old == null) {
                        PeopleLogic.create(entryKind, name.text.toString(), note.text.toString(), spot.text.toString(), now, now)
                    } else {
                        PeopleLogic.edit(old, name.text.toString(), note.text.toString(), spot.text.toString(), now)
                    }
                    PeopleBook.put(this, entry)
                    render()
                    if (PeopleBook.hasToken(this)) sync()
                }
            }
            .setNegativeButton("Cancel", null)
        if (old != null) {
            dialog.setNeutralButton("Delete") { _, _ ->
                PeopleBook.put(this, PeopleLogic.remove(old, System.currentTimeMillis()))
                render()
                if (PeopleBook.hasToken(this)) sync()
            }
        }
        dialog.show()
    }

    private fun sync() {
        status.text = "Online save ho raha hai..."
        PeopleSync.sync(this) { result ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                render()
                status.text = result.message
            }
        }
    }

    private fun setup() {
        val token = EditText(this).apply {
            hint = "GitHub token (ghp_... ya github_pat_...)"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val steps = text(
            "Ek baar ka kaam:\n" +
                "1. github.com par login karo.\n" +
                "2. Settings > Developer settings > Personal access tokens > Tokens (classic) > Generate new token (classic).\n" +
                "3. Note: Sahayak. Expiration: No expiration. Sirf 'repo' tick karo.\n" +
                "4. Generate karke token yahan paste karo.\n\n" +
                "App aapke account mein private repo 'sahayak-data' khud bana legi. Token sirf is phone par locked rehta hai.",
            14f
        )
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(steps)
            addView(token)
        }
        AlertDialog.Builder(this)
            .setTitle("Online setup")
            .setView(body)
            .setPositiveButton("Save") { _, _ ->
                if (token.text.toString().isNotBlank()) {
                    PeopleBook.saveToken(this, token.text.toString())
                    sync()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
