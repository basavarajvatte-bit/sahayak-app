package com.sahayak.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.VideoView

/** Idea likho, Sahayak animated video bana deta hai. */
class VideoActivity : Activity() {
    private lateinit var idea: EditText
    private lateinit var myScript: EditText
    private lateinit var poemBox: EditText
    private lateinit var placeBox: android.widget.Spinner
    private lateinit var who: RadioGroup
    private lateinit var length: RadioGroup
    private lateinit var music: android.widget.CheckBox
    private lateinit var status: TextView
    private lateinit var script: TextView
    private lateinit var player: VideoView
    private lateinit var after: LinearLayout
    private lateinit var makeButton: Button
    private var made: Uri? = null
    private var story: Story? = null
    @Volatile private var working = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(words: String, size: Float, bold: Boolean = false) = TextView(this).apply {
        text = words
        textSize = size
        setTextColor(0xFF1D2433.toInt())
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(8), 0, dp(4))
    }

    private fun button(words: String, action: () -> Unit) = Button(this).apply {
        text = words
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun radios(names: List<String>, base: Int) = RadioGroup(this).apply {
        orientation = RadioGroup.HORIZONTAL
        names.forEachIndexed { i, n -> addView(RadioButton(context).apply { id = base + i; text = n; textSize = 16f }) }
        check(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF4F6FA.toInt())
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }
        setContentView(ScrollView(this).apply { addView(page) })
        page.addView(text("Idea Video", 24f, true))
        page.addView(text("Write your idea. Sahayak writes a small story and makes an animated video on this phone.", 14f))
        page.addView(button("🎨 Video to Anime") { startActivity(Intent(this@VideoActivity, AnimeConvertActivity::class.java)) })
        page.addView(text("Pick a video from your phone and Sahayak turns it into an anime video, on this phone.", 13f))
        idea = EditText(this).apply {
            hint = "For example: Baby dances in the jungle and meets a happy frog"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 3
        }
        page.addView(idea)
        page.addView(text("Poem (optional)", 16f, true))
        page.addView(text("Paste a poem here, one line per row. The character recites it with soft music and each word lights up as it is spoken. Or leave this empty and write \"poem about rain\" in the idea box.", 13f))
        poemBox = EditText(this).apply {
            hint = "Little star up in the sky,\nShining bright and oh so high."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 4
        }
        page.addView(poemBox)
        page.addView(text("My script (optional)", 16f, true))
        page.addView(text("Write your own story, one scene per line. Start with an action and a colon. Leave empty and Sahayak writes the story.\nBaby actions: feast, guitar, dance, hop, eat, drive, swing, happy, excited, sad, surprised, sleepy, grumpy, thinking\nAdd in curly brackets: {Yum!} big word, {hearts} {sparkles} {stars} {bubbles} effects, {close} close-up", 13f))
        myScript = EditText(this).apply {
            hint = "feast: {sparkles}\nfeast: Mmm mango! {close}\nfeast: {Yum!} {hearts}\ndance: Happy baby!"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 4
        }
        page.addView(myScript)
        page.addView(text("Place", 16f, true))
        placeBox = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@VideoActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Auto") + StoryLogic.PLACES.map { it.replaceFirstChar(Char::uppercase) })
        }
        page.addView(placeBox)
        page.addView(text("Character", 16f, true))
        who = radios(listOf("Baby", "Chhotu"), WHO_IDS)
        page.addView(who)
        page.addView(text("Length", 16f, true))
        length = radios(listOf("10 sec", "15 sec", "30 sec", "60 sec"), LENGTH_IDS)
        page.addView(length)
        music = android.widget.CheckBox(this).apply { text = "Background music"; isChecked = true; textSize = 16f }
        page.addView(music)
        makeButton = button("Make video") { make() }
        page.addView(makeButton)
        status = text("", 15f, true)
        page.addView(status)
        player = VideoView(this)
        page.addView(player, LinearLayout.LayoutParams(dp(270), dp(480)).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL })
        player.visibility = android.view.View.GONE
        after = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = android.view.View.GONE }
        after.addView(button("Add to YouTube list") { addTo(ShortsQueue) })
        after.addView(button("Add to Instagram list") { addTo(ReelsQueue) })
        after.addView(button("Share") { share() })
        after.addView(button("Make another version") { make() })
        page.addView(after)
        script = text("", 14f)
        page.addView(script)
    }

    private fun make() {
        if (working) return
        val words = idea.text.toString().trim()
        val own = myScript.text.toString().trim()
        val pasted = PoemLogic.lines(poemBox.text.toString())
        if (words.isEmpty() && own.isEmpty() && pasted.isEmpty()) {
            status.text = "Write your idea, your poem or your script first."
            return
        }
        val key = SecureStore(getSharedPreferences("sahayak", Context.MODE_PRIVATE)).load()
        val chosenPlace = StoryLogic.PLACES.getOrNull(placeBox.selectedItemPosition - 1)
        val character = if (who.checkedRadioButtonId == WHO_IDS) "baby" else "chhotu"
        val seconds = listOf(10, 15, 30, 60)[(length.checkedRadioButtonId - LENGTH_IDS).coerceIn(0, 3)]
        val withMusic = music.isChecked
        working = true
        makeButton.isEnabled = false
        after.visibility = android.view.View.GONE
        player.visibility = android.view.View.GONE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        status.text = "Writing the story"
        val app = applicationContext
        Thread {
            val result = try {
                val scripted = if (own.isEmpty()) null else
                    StoryLogic.fromScript(own, character, chosenPlace ?: StoryLogic.offline(words, character, seconds).scenes[0].place, words)
                val planner = Planner(GeminiLive.newClient(), key, STORY_TIMEOUT_S)
                var built: Story? = scripted
                var note = ""
                if (built == null && (pasted.isNotEmpty() || PoemLogic.wantsPoem(words))) {
                    // Poem: chipkayi hui, ya Gemini ki likhi, ya Sahayak ki apni
                    var rows = pasted
                    val count = PoemLogic.lineCount(seconds)
                    if (rows.isEmpty() && key.isNotEmpty()) {
                        runOnUiThread { status.text = "Writing the poem" }
                        rows = planner.poem(words, count)?.let { PoemLogic.lines(it).take(count) }.orEmpty()
                        if (rows.isEmpty()) RunLog.add(app, "poem failed: " + planner.lastError)
                    }
                    if (rows.isEmpty()) {
                        rows = PoemLogic.builtIn(words, count)
                        note = "Gemini did not write a poem (" + planner.lastError.ifEmpty { "no key" } + "), so Sahayak used its own poem. Paste your poem in the Poem box to choose every line."
                    }
                    built = PoemLogic.fromPoem(rows, character, chosenPlace, if (pasted.isEmpty()) "" else words, seconds)
                }
                for (attempt in 1..STORY_TRIES) {
                    if (built != null || key.isEmpty()) break
                    val answer = planner.storyboard(words, character, seconds)
                    built = answer?.let { StoryLogic.parse(it, character) }
                    if (built != null) break
                    RunLog.add(app, "story try $attempt failed: " + planner.lastError + " " + answer?.take(200))
                    runOnUiThread { status.text = "Writing the story again" }
                }
                if (built == null) {
                    RunLog.add(app, "story offline: " + planner.lastError)
                    built = StoryLogic.offline(words, character, seconds)
                    note = "Gemini did not answer (" + planner.lastError.ifEmpty { "no key" } + "), so Sahayak used a simple story. Write My script to choose every line."
                    runOnUiThread { status.text = note }
                }
                val story = built!!.let { s -> if (chosenPlace == null) s else s.copy(scenes = s.scenes.map { it.copy(place = chosenPlace) }) }
                    .copy(music = withMusic)
                runOnUiThread {
                    showScript(story)
                    if (note.isNotEmpty()) script.append("\n\n" + note)
                }
                val uri = VideoMaker(app).make(story) { line -> runOnUiThread { status.text = line } }
                RunLog.add(app, "idea video made " + story.title)
                story to uri
            } catch (e: Exception) {
                RunLog.add(app, "idea video failed " + e.message)
                runOnUiThread { status.text = "Video not made: " + (e.message ?: "unknown problem") }
                null
            }
            runOnUiThread {
                working = false
                makeButton.isEnabled = true
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (result != null) show(result.first, result.second)
            }
        }.start()
    }

    private fun showScript(built: Story) {
        story = built
        script.text = "Story: " + built.title + "\n" + built.scenes.joinToString("\n") {
            "• " + it.place + ", " + it.action + (if (it.line.isBlank()) "" else ": \"" + it.line + "\"")
        }
    }

    private fun show(built: Story, uri: Uri) {
        made = uri
        status.text = "Video ready and saved in Gallery, Movies/Sahayak."
        player.visibility = android.view.View.VISIBLE
        player.setVideoURI(uri)
        player.setOnPreparedListener { it.isLooping = true; player.start() }
        after.visibility = android.view.View.VISIBLE
        if (built.caption.isNotBlank()) script.append("\n\nCaption idea: " + built.caption)
    }

    private fun addTo(queue: UploadQueue) {
        val uri = made ?: return
        var name = "video.mp4"
        var size = 0L
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                name = it.getString(0).orEmpty()
                size = it.getLong(1)
            }
        }
        val added = queue.add(this, uri, name, size, true)
        story?.caption?.takeIf { added && it.isNotBlank() }?.let { caption ->
            queue.items(this).lastOrNull()?.optString("id")?.let { queue.setCaption(this, it, caption) }
        }
        status.text = if (added) "Added to the " + queue.label + " list." else "Already in the " + queue.label + " list."
    }

    private fun share() {
        val uri = made ?: return
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share video"
        ))
    }

    companion object {
        private const val WHO_IDS = 3_000
        private const val LENGTH_IDS = 4_000
        private const val STORY_TIMEOUT_S = 90L
        private const val STORY_TRIES = 2
    }
}
