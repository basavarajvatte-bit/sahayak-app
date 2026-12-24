package com.sahayak.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentCallbacks2
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.util.LruCache
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Sahayak ka PDF viewer. Phone mein kahin bhi PDF kholo to "Open with" mein Sahayak aata hai.
 * Sahayak ke andar "📄 Open a PDF" se bhi file chun sakte ho. Pages upar-neeche scroll, zoom, share.
 *
 * Badi PDF (100 MB+, 1000+ pages) ke liye:
 * - file ki poori copy nahi banti (seedha khulti hai), isliye pehla page turant dikhta hai
 * - sirf wahi pages banate hain jo screen par hain; door gaye pages ki tasveer hat jaati hai
 * - page ka size tab padhte hain jab wo page banta hai (1000 pages ek saath nahi padhte)
 * - search ke liye text peeche, kam memory me padhte hain
 * - pichhla page aur zoom yaad rehta hai
 */
class PdfActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    // Split ka kaam alag dhaage par, taaki pages banne me rukawat na aaye
    private val splitter = Executors.newSingleThreadExecutor()
    @Volatile private var splitting = false
    // App abhi screen par hai? (kaam khatam hone par notification dikhana hai ya nahi)
    @Volatile private var inFront = false
    private var renderer: PdfRenderer? = null
    private var fd: ParcelFileDescriptor? = null
    private var file: File? = null
    private var source: Uri? = null
    private var count = 0
    private var zoom = 1.0f
    // Zoom badalne se pehle wala zoom: naya saaf page banne tak purani tasveer dikhti rahe (khali safed na chamke)
    private var prevZoom = 1.0f
    // Khuli hui PDF ka size (bytes); pata na ho to -1. "Chhoti karo" me purana-naya size dikhane ke liye.
    private var sizeBytes = -1L

    // Har page ka asli size (0 = abhi pata nahi). Pata na ho to pehle page jitna maanke dikhate hain.
    private var pw = IntArray(0)
    private var ph = IntArray(0)
    private var defW = 612
    private var defH = 792
    private var relayoutPending = false

    // Photo wali bhaari PDF: pehle dhundhli tasveer, phir saaf
    private var heavy = false
    private var resumeKey: String? = null
    private var copySlot = 0

    private val cache = object : LruCache<String, Bitmap>(maxOf(16, (Runtime.getRuntime().maxMemory() / 1024 / 6).toInt())) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private lateinit var list: ListView
    private lateinit var scroller: HorizontalScrollView
    private lateinit var title: TextView
    private lateinit var pageText: TextView
    private lateinit var status: TextView
    private lateinit var loading: ProgressBar
    private lateinit var note: TextView
    private lateinit var zoomText: TextView
    private val adapter = Pages()

    // ----- Search -----
    private val indexer = Executors.newSingleThreadExecutor()
    @Volatile private var openId = 0
    @Volatile private var indexLimited = false
    private val pageTexts = mutableListOf<String>()
    private val pageChars = mutableListOf<List<PdfLogic.Box?>>()
    private var indexDone = false
    private var matches = emptyList<PdfLogic.Match>()
    private var current = 0
    private lateinit var searchRow: LinearLayout
    private lateinit var searchField: EditText
    private lateinit var searchText: TextView
    private val searchSoon = Runnable { runSearch(false) }
    private val hideNote = Runnable { if (::note.isInitialized) note.visibility = View.GONE }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun small(words: String, action: () -> Unit) = Button(this).apply {
        text = words
        isAllCaps = false
        textSize = 15f
        minWidth = 0
        minimumWidth = 0
        setPadding(dp(8), 0, dp(8), 0)
        setOnClickListener { action() }
    }

    /** Page ka size: pata ho to wahi, warna pehle page jitna. */
    private fun sizeOf(i: Int): Pair<Int, Int> =
        if (i in pw.indices && pw[i] > 0 && ph[i] > 0) pw[i] to ph[i] else defW to defH

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF4B5563.toInt())
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(12), dp(8), dp(12), dp(4))
        }
        title = TextView(this).apply {
            textSize = 17f
            setTextColor(0xFF1D2433.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        bar.addView(title)
        val buttons = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        buttons.addView(small("➖") { zoomFromCenter(PdfLogic.zoomOut(zoom)) })
        zoomText = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFF667085.toInt())
            setPadding(dp(4), 0, dp(4), 0)
        }
        buttons.addView(zoomText)
        buttons.addView(small("➕") { zoomFromCenter(PdfLogic.zoomIn(zoom)) })
        pageText = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFF1D2433.toInt())
            gravity = Gravity.CENTER
        }
        buttons.addView(pageText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        buttons.addView(small("🔍") { toggleSearch() })
        buttons.addView(small("✂️") { askSplit() })
        buttons.addView(small("🗜️") { askSqueeze() })
        buttons.addView(small("📤") { share() })
        buttons.addView(small("📂") { pick() })
        bar.addView(buttons)
        searchRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        searchField = EditText(this).apply {
            hint = "PDF mein dhoondo"
            textSize = 16f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEARCH) {
                    runSearch(true)
                    hideKeyboard()
                    true
                } else false
            }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) {
                    main.removeCallbacks(searchSoon)
                    main.postDelayed(searchSoon, 400)
                }
            })
        }
        searchRow.addView(searchField, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        searchText = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF667085.toInt())
            setPadding(dp(4), 0, dp(4), 0)
        }
        searchRow.addView(searchText)
        searchRow.addView(small("◀") { step(-1) })
        searchRow.addView(small("▶") { step(1) })
        searchRow.addView(small("✕") { toggleSearch() })
        bar.addView(searchRow)
        page.addView(bar)
        note = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            setBackgroundColor(0xFF1F2937.toInt())
            setPadding(dp(12), dp(6), dp(12), dp(6))
            visibility = View.GONE
        }
        page.addView(note)
        status = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(40), dp(20), dp(12))
        }
        page.addView(status)
        loading = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true
            visibility = View.GONE
        }
        page.addView(loading, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(10)).apply {
            setMargins(dp(24), 0, dp(24), dp(12))
        })
        scroller = HorizontalScrollView(this).apply { isFillViewport = true }
        list = ListView(this).apply {
            divider = null
            dividerHeight = 0
            adapter = this@PdfActivity.adapter
            setOnTouchListener { _, e ->
                taps.onTouchEvent(e)
                false
            }
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView?, state: Int) = Unit
                override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) {
                    pageText.text = PdfLogic.pageLabel(first + 1, count)
                }
            })
        }
        scroller.addView(list, ViewGroup.LayoutParams(resources.displayMetrics.widthPixels, ViewGroup.LayoutParams.MATCH_PARENT))
        page.addView(scroller, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(page)
        zoomText.text = "100%"
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        if (uri == null) {
            title.text = "PDF"
            if (renderer == null) {
                status.text = "Koi PDF nahi khuli. 📂 dabake phone se PDF chuno."
                pick()
            }
            return
        }
        open(uri)
    }

    private fun pick() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf"), PICK)
        } catch (e: RuntimeException) {
            Toast.makeText(this, "Is phone mein file chunne ka option nahi mila", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == PICK && resultCode == RESULT_OK && uri != null) open(uri)
    }

    private fun nameOf(uri: Uri): String? = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: RuntimeException) {
        null
    } ?: uri.lastPathSegment

    /** File ka size (bytes), pata na ho to -1. */
    private fun bytesOf(uri: Uri): Long = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
        } ?: -1L
    } catch (e: RuntimeException) {
        -1L
    }

    /**
     * File ko seedha kholo (copy nahi), taaki badi PDF bhi turant khule.
     * Agar wo app seedha padhne nahi deti, to hi Sahayak ki apni jagah copy karo (percent ke saath).
     */
    private fun open(uri: Uri) {
        saveResume()
        status.visibility = View.VISIBLE
        status.text = "PDF khul rahi hai…"
        loading.isIndeterminate = true
        loading.visibility = View.VISIBLE
        note.visibility = View.GONE
        val name = nameOf(uri)
        title.text = PdfLogic.title(name)
        worker.execute {
            val answer: String? = try {
                var pfd: ParcelFileDescriptor? = null
                var r: PdfRenderer? = null
                var copy: File? = null
                var bytes = -1L
                val direct = try {
                    contentResolver.openFileDescriptor(uri, "r")
                } catch (e: Exception) {
                    null
                }
                if (direct != null) {
                    try {
                        r = PdfRenderer(direct)
                        pfd = direct
                        bytes = direct.statSize
                    } catch (e: SecurityException) {
                        direct.close()
                        throw e
                    } catch (e: IllegalArgumentException) {
                        direct.close() // seedha padhne layak nahi; copy se kholenge
                    } catch (e: IOException) {
                        direct.close()
                    }
                }
                if (r == null) {
                    val c = copyWithProgress(uri)
                    copy = c
                    val p = ParcelFileDescriptor.open(c, ParcelFileDescriptor.MODE_READ_ONLY)
                    pfd = p
                    try {
                        r = PdfRenderer(p)
                    } catch (e: Exception) {
                        p.close()
                        throw e
                    }
                    bytes = c.length()
                }
                val rr = r ?: throw IOException("no renderer")
                val usedFd = pfd ?: throw IOException("no fd")
                val n = rr.pageCount
                if (n <= 0) {
                    rr.close()
                    usedFd.close()
                    throw IOException("empty")
                }
                val first = try {
                    rr.openPage(0).use { it.width to it.height }
                } catch (e: Exception) {
                    rr.close()
                    usedFd.close()
                    throw e
                }
                val localCopy = copy
                main.post {
                    closeRenderer()
                    fd = usedFd
                    renderer = rr
                    file = localCopy
                    source = uri
                    count = n
                    sizeBytes = bytes
                    defW = first.first
                    defH = first.second
                    pw = IntArray(n).also { it[0] = first.first }
                    ph = IntArray(n).also { it[0] = first.second }
                    heavy = PdfLogic.isHeavy(bytes, n)
                    indexLimited = false
                    cache.evictAll()
                    // Naya PDF: zoom 100% se shuru
                    zoom = 1.0f
                    prevZoom = 1.0f
                    resetLive()
                    zoomText.text = "100%"
                    list.layoutParams = list.layoutParams.apply { width = resources.displayMetrics.widthPixels }
                    scroller.scrollTo(0, 0)
                    status.visibility = View.GONE
                    loading.visibility = View.GONE
                    pageText.text = PdfLogic.pageLabel(1, n)
                    adapter.notifyDataSetChanged()
                    this.list.setSelection(0)
                    // Pichhli baar kahan tak padha tha, wahin se kholo
                    val key = PdfLogic.resumeKey(name, bytes)
                    resumeKey = key
                    val saved = PdfLogic.unpackResume(getSharedPreferences(PREFS, MODE_PRIVATE).getString(key, null))
                    if (saved != null) {
                        val savedPage = saved.first.coerceIn(0, n - 1)
                        val savedZoom = PdfLogic.clampZoom(saved.second)
                        if (savedZoom != 1.0f) setZoom(savedZoom)
                        this.list.setSelection(savedPage)
                        pageText.text = PdfLogic.pageLabel(savedPage + 1, n)
                    }
                    showNote(
                        if (saved != null && saved.first > 0) "Pichhli baar page ${saved.first + 1} tak padha tha. Wahin se khol di. Search peeche taiyaar ho raha hai."
                        else "Page 1 dikh gaya. Baaki peeche taiyaar ho raha hai."
                    )
                    startIndex(localCopy, uri)
                }
                null
            } catch (e: SecurityException) {
                "Ye PDF password se band hai. Sahayak abhi password wali PDF nahi khol sakta."
            } catch (e: IOException) {
                "Ye PDF khul nahi payi. File kharab ho sakti hai, ya poori download nahi hui."
            } catch (e: RuntimeException) {
                "Ye PDF khul nahi payi."
            } catch (e: OutOfMemoryError) {
                "Phone ki memory kam padh gayi. Dusre khule apps band karke dobara try karo."
            }
            if (answer != null) main.post {
                status.visibility = View.VISIBLE
                loading.visibility = View.GONE
                status.text = answer
            }
        }
    }

    /** Phone ki cache me copy (alag-alag naam, taaki khuli hui purani PDF na bigde). Percent dikhata hai. */
    private fun copyWithProgress(uri: Uri): File {
        copySlot = (copySlot + 1) % 2
        val out = File(cacheDir, "pdf/open$copySlot.pdf")
        out.parentFile?.mkdirs()
        val total = bytesOf(uri)
        val input = try {
            contentResolver.openInputStream(uri)
        } catch (e: SecurityException) {
            throw IOException("no permission")
        }
        if (input == null) throw IOException("no stream")
        input.use { ins ->
            out.outputStream().use { os ->
                val buf = ByteArray(256 * 1024)
                var done = 0L
                var last = -1
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    os.write(buf, 0, n)
                    done += n
                    if (total > 0) {
                        val p = PdfLogic.percent(done, total)
                        if (p != last) {
                            last = p
                            main.post {
                                loading.isIndeterminate = false
                                loading.progress = p
                                status.text = "PDF phone me utar rahi hai… $p%"
                            }
                        }
                    }
                }
            }
        }
        return out
    }

    private fun showNote(words: String) {
        note.text = words
        note.visibility = View.VISIBLE
        main.removeCallbacks(hideNote)
        main.postDelayed(hideNote, 6000)
    }

    /** Pichhla page aur zoom yaad rakho. */
    private fun saveResume() {
        val key = resumeKey ?: return
        if (renderer == null || count <= 0) return
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(key, PdfLogic.packResume(list.firstVisiblePosition.coerceIn(0, count - 1), zoom))
            .apply()
    }

    override fun onResume() {
        super.onResume()
        inFront = true
    }

    override fun onPause() {
        inFront = false
        saveResume()
        super.onPause()
    }

    /** Lambe kaam (chhoti karna / split) ke dauran app ko zinda rakhne wali service chalu/band karo. */
    private fun keepAlive(on: Boolean, text: String = "") {
        try {
            val i = Intent(this, KeepAliveService::class.java).putExtra(KeepAliveService.EXTRA_TEXT, text)
            if (on) startForegroundService(i) else stopService(i)
        } catch (e: Exception) {
            // Service na chale to bhi kaam chalega, bas background me rukne ka khatra rahega
        }
    }

    /** Kaam khatam ho gaya par app samne nahi hai: notification se batao (notification ki ijazat ho tabhi). */
    private fun notifyDone(text: String) {
        try {
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) return
            val manager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
            manager.createNotificationChannel(
                android.app.NotificationChannel("pdf_done", "PDF taiyaar", android.app.NotificationManager.IMPORTANCE_DEFAULT)
            )
            val n = android.app.Notification.Builder(this, "pdf_done")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Sahayak PDF")
                .setContentText(text)
                .setStyle(android.app.Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .build()
            manager.notify(7710, n)
        } catch (e: Exception) {
            // Notification na dikhe to koi baat nahi, file to save ho chuki hai
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Phone ki memory kam ho to purani page-tasveerein hata do (dikhne wale pages dobara ban jayenge)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) cache.evictAll()
    }

    /**
     * Zoom badlo. fx, fy = page par wo jagah (list ke andar) jo zoom ke baad destX, destY par (scroller ke andar)
     * dikhni chahiye. destX/destY na do to wo jagah screen par wahin rahegi jahan abhi hai.
     */
    private fun setZoom(z: Float, fx: Float = -1f, fy: Float = -1f, destX: Float = Float.NaN, destY: Float = Float.NaN) {
        if (z == zoom || renderer == null) return
        val f = z / zoom
        val y = if (fy >= 0) fy.toInt() else 0
        var pos = if (fy >= 0) list.pointToPosition(maxOf(0, fx.toInt()), y) else AbsListView.INVALID_POSITION
        if (pos == AbsListView.INVALID_POSITION) pos = list.firstVisiblePosition
        val child = list.getChildAt(pos - list.firstVisiblePosition)
        val inside = if (child != null) y - child.top else 0
        val screenX = when {
            !destX.isNaN() -> destX
            fx >= 0 -> fx - scroller.scrollX
            else -> 0f
        }
        val screenY = if (!destY.isNaN()) destY else y.toFloat()
        prevZoom = zoom
        zoom = z
        zoomText.text = "${(z * 100).toInt()}%"
        pruneCache()
        list.layoutParams = list.layoutParams.apply { width = (resources.displayMetrics.widthPixels * z).toInt() }
        adapter.notifyDataSetChanged()
        list.setSelectionFromTop(pos, (screenY - inside * f).toInt())
        val newX = if (fx >= 0) (fx * f - screenX).toInt() else (scroller.scrollX * f).toInt()
        // Layout poora hone ke baad, par screen par banne se pehle: scroll lagao aur khinchav hatao (jhatka na lage)
        scroller.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val o = scroller.viewTreeObserver
                if (o.isAlive) o.removeOnPreDrawListener(this)
                scroller.scrollTo(newX.coerceAtLeast(0), 0)
                resetLive()
                return true
            }
        })
    }

    /** Purane zoom ke page-tasveer hata do, bas abhi wale aur pichhle zoom ki rakho (memory bachti hai). */
    private fun pruneCache() {
        val keep1 = "@$zoom"
        val keep2 = "@$prevZoom"
        for (k in cache.snapshot().keys) if (!k.endsWith(keep1) && !k.endsWith(keep2)) cache.remove(k)
    }

    // ----- Smooth zoom: ungli ke saath pages turant khinchte hain, saaf tasveer baad me banti hai -----

    private val loc = IntArray(2)
    private var zoomAnim: ValueAnimator? = null
    private var swallow = false
    private var curEvent: MotionEvent? = null
    private var pinchS = 1f
    private var pinchAx = 0f
    private var pinchAy = 0f
    private var pinchDx = 0f
    private var pinchDy = 0f

    /** Khinchav hata do (pages apni asli jagah par). */
    private fun resetLive() {
        if (!::list.isInitialized) return
        list.scaleX = 1f
        list.scaleY = 1f
        list.translationX = 0f
        list.translationY = 0f
    }

    /**
     * Pages ko sirf khincho (GPU se, turant). s = kitna bada (1 = jaisa hai). (ax, ay) = page ki wo jagah (list ke andar)
     * jo (destX, destY) par (scroller ke andar) dikhni chahiye. Aakhir me setZoom bilkul yahi jagah banata hai.
     */
    private fun applyLive(s: Float, ax: Float, ay: Float, destX: Float, destY: Float) {
        val newW = resources.displayMetrics.widthPixels * zoom * s
        val maxX = maxOf(0f, newW - scroller.width)
        val sx = (ax * s - destX).coerceIn(0f, maxX)
        list.pivotX = 0f
        list.pivotY = 0f
        list.scaleX = s
        list.scaleY = s
        list.translationX = scroller.scrollX - sx
        list.translationY = destY - ay * s
    }

    /** Zoom pakka karo: saaf pages banao. */
    private fun commitZoom(z: Float, ax: Float, ay: Float, destX: Float, destY: Float) {
        val target = Math.round(PdfLogic.clampZoom(z) * 100) / 100f
        if (renderer == null || Math.abs(target - zoom) < 0.005f) {
            resetLive()
            zoomText.text = "${(zoom * 100).toInt()}%"
            return
        }
        setZoom(target, ax, ay, destX, destY)
    }

    /** Naram animation ke saath zoom (double tap, ➕ ➖). (ax, ay) = list ke andar wo jagah jo screen par wahin rahe. */
    private fun animateZoom(target: Float, ax: Float, ay: Float) {
        val t = PdfLogic.clampZoom(target)
        if (renderer == null || zoomAnim != null || Math.abs(t - zoom) < 0.005f) return
        val z0 = zoom
        val destX = ax - scroller.scrollX
        val total = Math.log((t / z0).toDouble()).toFloat()
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = 220
        anim.interpolator = DecelerateInterpolator()
        anim.addUpdateListener { a ->
            val s = Math.exp((total * (a.animatedValue as Float)).toDouble()).toFloat()
            applyLive(s, ax, ay, destX, ay)
            zoomText.text = "${(z0 * s * 100).toInt()}%"
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                zoomAnim = null
                commitZoom(t, ax, ay, destX, ay)
            }
        })
        zoomAnim = anim
        anim.start()
    }

    /** ➕ ➖ : screen ke beech wali jagah ko pakad ke zoom. */
    private fun zoomFromCenter(target: Float) {
        animateZoom(target, scroller.scrollX + scroller.width / 2f, scroller.height / 2f)
    }

    /** Do ungli se pinch: jitna chaho utna zoom (100% se 400%), ungliyon ke saath page khinchta hai. */
    private val pinch by lazy {
        ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: ScaleGestureDetector): Boolean {
                if (renderer == null || zoomAnim != null) return false
                scroller.getLocationInWindow(loc)
                val fx = d.focusX - loc[0]
                val fy = d.focusY - loc[1]
                if (fx < 0 || fy < 0 || fx > scroller.width || fy > scroller.height) return false
                pinchS = 1f
                pinchAx = fx + scroller.scrollX
                pinchAy = fy
                pinchDx = fx
                pinchDy = fy
                swallow = true
                cancelChildren()
                return true
            }

            override fun onScale(d: ScaleGestureDetector): Boolean {
                pinchS = (pinchS * d.scaleFactor).coerceIn(PdfLogic.MIN_ZOOM / zoom, PdfLogic.MAX_ZOOM / zoom)
                scroller.getLocationInWindow(loc)
                pinchDx = d.focusX - loc[0]
                pinchDy = d.focusY - loc[1]
                applyLive(pinchS, pinchAx, pinchAy, pinchDx, pinchDy)
                zoomText.text = "${(zoom * pinchS * 100).toInt()}%"
                return true
            }

            override fun onScaleEnd(d: ScaleGestureDetector) {
                commitZoom(zoom * pinchS, pinchAx, pinchAy, pinchDx, pinchDy)
            }
        }).apply { isQuickScaleEnabled = false }
    }

    /** Pinch shuru hote hi list/scroller ka chal raha scroll roko (wo ungli ka kaam nahi ab). */
    private fun cancelChildren() {
        val e = curEvent ?: return
        val c = MotionEvent.obtain(e)
        c.action = MotionEvent.ACTION_CANCEL
        super.dispatchTouchEvent(c)
        c.recycle()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // Animation chal rahi ho to nayi ungli ko abhi mat suno
        if (zoomAnim != null && ev.actionMasked == MotionEvent.ACTION_DOWN) swallow = true
        curEvent = ev
        pinch.onTouchEvent(ev)
        if (swallow) {
            val a = ev.actionMasked
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) swallow = false
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Double tap: kitna bhi zoom ho, wapas 100% (asli size); 100% par ho to 200% (tap wali jagah par). */
    private val taps by lazy {
        android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                animateZoom(PdfLogic.doubleTapZoom(zoom), e.x, e.y)
                return true
            }
        })
    }

    private fun share() {
        val uri = source
        if (uri == null || renderer == null) {
            Toast.makeText(this, "Pehle koi PDF kholo", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            // Wahi asli file aage bhejo (jis app se aayi thi, usne padhne ki ijazat di hai)
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/pdf")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "PDF bhejo"))
        } catch (e: Exception) {
            Toast.makeText(this, "Share nahi ho paya", Toast.LENGTH_SHORT).show()
        }
    }

    private fun closeRenderer() {
        synchronized(this) {
            try {
                renderer?.close()
                fd?.close()
            } catch (e: Exception) {
                // Pehle hi band
            }
            renderer = null
            fd = null
        }
    }

    override fun onDestroy() {
        zoomAnim?.let {
            it.removeAllListeners()
            it.cancel()
        }
        zoomAnim = null
        openId++
        main.removeCallbacks(hideNote)
        indexer.shutdownNow()
        worker.shutdownNow()
        // Split / chhoti karne ka kaam chal raha ho to use poora hone do (Back dabane se file adhuri na reh jaye)
        if (splitting) splitter.shutdown() else splitter.shutdownNow()
        closeRenderer()
        super.onDestroy()
    }

    /**
     * Ek page ki tasveer banao (peeche ke dhaage par). PdfRenderer ek baar mein ek hi page kholne deta hai.
     * Page ka asli size yahin pata chalta hai; pehle page se alag ho to list ko dobara naap dete hain.
     */
    private fun render(index: Int, z: Float): Bitmap? = synchronized(this) {
        val r = renderer ?: return null
        if (index !in pw.indices) return null
        return try {
            r.openPage(index).use { page ->
                if (pw[index] == 0) {
                    pw[index] = page.width
                    ph[index] = page.height
                    if (page.width != defW || page.height != defH) relayoutSoon()
                }
                val (w, h) = PdfLogic.bitmapSize(resources.displayMetrics.widthPixels - dp(8), z, page.width, page.height)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            }
        } catch (e: OutOfMemoryError) {
            cache.evictAll()
            null
        } catch (e: RuntimeException) {
            null
        }
    }

    /** Kisi page ka size pehle page se alag nikla: list ko ek baar dobara naapo (baar-baar nahi). */
    private fun relayoutSoon() {
        main.post {
            if (relayoutPending) return@post
            relayoutPending = true
            main.postDelayed({
                relayoutPending = false
                adapter.notifyDataSetChanged()
            }, 400)
        }
    }

    /** Page banane ka kaam line me lagao. Page door chala gaya ho to chhod do. Photo wali PDF me pehle dhundhli tasveer. */
    private fun queueRender(view: PageView, position: Int, z: Float, key: String) {
        worker.execute {
            if (view.key != key) return@execute
            if (heavy) {
                val low = render(position, z * 0.35f)
                if (low != null) main.post {
                    if (view.key == key && cache.get(key) == null) view.setImageBitmap(low)
                }
                if (view.key != key) return@execute
            }
            val bmp = render(position, z)
            main.post {
                if (bmp == null) {
                    if (view.key == key) showFailed(view, position, z, key)
                    return@post
                }
                cache.put(key, bmp)
                if (view.key == key) view.setImageBitmap(bmp)
            }
        }
    }

    /** Ek page na bane to sirf wahi page "dobara try karo" dikhaye, poora app nahi ruke. */
    private fun showFailed(view: PageView, position: Int, z: Float, key: String) {
        view.failed = true
        view.setOnClickListener {
            view.failed = false
            view.setOnClickListener(null)
            view.isClickable = false
            queueRender(view, position, z, key)
        }
    }

    private inner class Pages : BaseAdapter() {
        override fun getCount(): Int = this@PdfActivity.count
        override fun getItem(position: Int): Any = position
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = (convertView as? PageView) ?: PageView().apply {
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            if (view.isClickable) {
                view.setOnClickListener(null)
                view.isClickable = false
            }
            view.failed = false
            val z = zoom
            val key = "$position@$z"
            view.key = key
            val (pw, ph) = sizeOf(position)
            val (w, h) = PdfLogic.bitmapSize(resources.displayMetrics.widthPixels - dp(8), z, pw, ph)
            view.minimumHeight = h
            val have = cache.get(key)
            view.layoutParams = AbsListView.LayoutParams(w + dp(8), h + dp(8))
            view.marks = marksFor(position)
            if (have != null) {
                view.setImageBitmap(have)
            } else {
                // Naya saaf page banne tak pichhle zoom ki tasveer (khinchi hui) dikhao, khali safed nahi
                view.setImageBitmap(if (prevZoom != z) cache.get("$position@$prevZoom") else null)
                view.setBackgroundColor(Color.WHITE)
                queueRender(view, position, z, key)
            }
            return view
        }
    }

    // ---------- Split ----------

    private fun numberField(hint: String, start: String) = EditText(this).apply {
        this.hint = hint
        setText(start)
        inputType = InputType.TYPE_CLASS_NUMBER
        isSingleLine = true
        textSize = 17f
    }

    private fun label(words: String) = TextView(this).apply {
        text = words
        textSize = 14f
        setPadding(0, dp(10), 0, 0)
    }

    private fun progress(words: String) {
        note.text = words
        note.visibility = View.VISIBLE
        main.removeCallbacks(hideNote)
    }

    /** ✂️ dabane par: kitne parts, aur kaun se page se kaun se page tak. */
    private fun askSplit() {
        if (renderer == null || count <= 0) {
            Toast.makeText(this, "Pehle koi PDF kholo", Toast.LENGTH_SHORT).show()
            return
        }
        if (splitting) {
            Toast.makeText(this, "Ek kaam chal raha hai, thoda ruko", Toast.LENGTH_SHORT).show()
            return
        }
        val total = count
        val partsBox = numberField("Kitne parts", "2")
        val fromBox = numberField("Kaun se page se", "1")
        val toBox = numberField("Kaun se page tak", total.toString())
        val info = TextView(this).apply {
            textSize = 14f
            setPadding(0, dp(12), 0, dp(4))
        }
        val normal = info.textColors
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
            addView(label("Kitne parts me todna hai?"))
            addView(partsBox)
            addView(label("Kaun se page se? (1 se $total)"))
            addView(fromBox)
            addView(label("Kaun se page tak? (1 se $total)"))
            addView(toBox)
            addView(info)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("✂️ PDF ke parts banao")
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("Aage (naam)", null)
            .setNegativeButton("Raho", null)
            .create()

        /** Teeno khaane padho. Galti ho to neeche likh do aur null do; theek ho to parts ka hisaab dikhao. */
        fun read(): Triple<Int, Int, Int>? {
            val f = fromBox.text.toString().trim().toIntOrNull()
            val t = toBox.text.toString().trim().toIntOrNull()
            val p = partsBox.text.toString().trim().toIntOrNull()
            val err = PdfLogic.splitCheck(f, t, p, total)
            if (err != null || f == null || t == null || p == null) {
                info.text = err.orEmpty()
                info.setTextColor(0xFFB42318.toInt())
                return null
            }
            info.text = PdfLogic.splitPreview(PdfLogic.splitRanges(f, t, p))
            info.setTextColor(normal)
            return Triple(f, t, p)
        }

        val watcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                read()
            }
        }
        listOf(partsBox, fromBox, toBox).forEach { it.addTextChangedListener(watcher) }
        dialog.setOnShowListener {
            read()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val v = read() ?: return@setOnClickListener
                dialog.dismiss()
                askNames(v.first, v.second, v.third)
            }
        }
        dialog.show()
    }

    /** Har part ka naam chuno. Pehle se ek naam bhara hota hai; seedha "Split karo" dabao to wahi rahega. */
    private fun askNames(from: Int, to: Int, parts: Int) {
        val ranges = PdfLogic.splitRanges(from, to, parts)
        if (ranges.isEmpty()) return
        val base = title.text.toString()
        val defaults = ranges.mapIndexed { i, r -> PdfLogic.partName(base, i + 1, ranges.size, r.first, r.last) }
        val boxes = ranges.mapIndexed { i, _ ->
            EditText(this).apply {
                setText(defaults[i].removeSuffix(".pdf"))
                inputType = InputType.TYPE_CLASS_TEXT
                isSingleLine = true
                textSize = 16f
                imeOptions = EditorInfo.IME_ACTION_NEXT
                setSelectAllOnFocus(true)
            }
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
            addView(label("Har part ka naam likho. Jo naam rehne dena hai, use waise hi chhod do. (.pdf khud lag jayega)"))
            ranges.forEachIndexed { i, r ->
                addView(label("Part ${i + 1} (pages ${r.first}-${r.last})"))
                addView(boxes[i])
            }
        }
        AlertDialog.Builder(this)
            .setTitle("✏️ Parts ke naam")
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("Split karo") { _, _ ->
                val typed = boxes.mapIndexed { i, b -> PdfLogic.customName(b.text.toString(), defaults[i]) }
                runSplit(from, to, parts, PdfLogic.uniqueNames(typed))
            }
            .setNegativeButton("Raho", null)
            .show()
    }

    /** Pages from..to ko `parts` barabar tukdon me todo; har tukda Downloads/Sahayak me alag PDF banke rakho. custom = har part ka naam (na ho to apne aap). */
    private fun runSplit(from: Int, to: Int, parts: Int, custom: List<String>? = null) {
        val uri = source ?: return
        val src = file
        val base = title.text.toString()
        val ranges = PdfLogic.splitRanges(from, to, parts)
        if (ranges.isEmpty()) return
        if (Build.VERSION.SDK_INT < 29) {
            Toast.makeText(this, "Split ke liye Android 10 ya naya phone chahiye", Toast.LENGTH_LONG).show()
            return
        }
        splitting = true
        keepAlive(true, "PDF ke parts ban rahe hain… app band mat karo")
        loading.isIndeterminate = true
        loading.visibility = View.VISIBLE
        progress("Split shuru ho raha hai…")
        splitter.execute {
            val names = ArrayList<String>()
            val saved = ArrayList<Uri>()
            // Kahan atka, ye galti ke saath dikhane ke liye
            var stage = "PDF kholte time"
            var held: ParcelFileDescriptor? = null
            val answer: String? = try {
                PDFBoxResourceLoader.init(applicationContext)
                File(cacheDir, "pdf").mkdirs()
                fun memory() = MemoryUsageSetting.setupTempFileOnly().setTempDir(File(cacheDir, "pdf"))
                val doc = if (src != null && src.exists()) {
                    PDDocument.load(src, memory())
                } else {
                    // Pehle seedha file jaise kholo (phone me badi copy nahi banti). Na khule to stream se.
                    var viaFd: PDDocument? = null
                    try {
                        val p = contentResolver.openFileDescriptor(uri, "r")
                        held = p
                        if (p != null) viaFd = PDDocument.load(File("/proc/self/fd/${p.fd}"), memory())
                    } catch (e: Exception) {
                        try {
                            held?.close()
                        } catch (x: Exception) {
                            // Pehle hi band
                        }
                        held = null
                    }
                    viaFd ?: run {
                        val input = contentResolver.openInputStream(uri) ?: throw IOException("file stream nahi mili")
                        input.use { PDDocument.load(it, memory()) }
                    }
                }
                doc.use { d ->
                    ranges.forEachIndexed { i, r ->
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        stage = "part ${i + 1} banate time (pages ${r.first}-${r.last})"
                        main.post { progress("Part ${i + 1} / ${ranges.size} ban raha hai… (pages ${r.first}-${r.last})") }
                        val out = PDDocument(memory())
                        try {
                            for (p in r) out.importPage(d.getPage(p - 1))
                            stage = "part ${i + 1} save karte time"
                            val name = custom?.getOrNull(i) ?: PdfLogic.partName(base, i + 1, ranges.size, r.first, r.last)
                            saved += saveToDownloads(name, out)
                            names += name
                        } finally {
                            try {
                                out.close()
                            } catch (e: Exception) {
                                // Pehle hi band
                            }
                        }
                    }
                }
                null
            } catch (e: InterruptedException) {
                "Split beech me ruk gaya."
            } catch (e: IOException) {
                "Split nahi ho paya. PDF kharab ho sakti hai, password wali ho sakti hai, ya phone me jagah kam hai.\n\nAtka: $stage\nKaran: ${PdfLogic.why(e)}"
            } catch (e: RuntimeException) {
                "Split nahi ho paya.\n\nAtka: $stage\nKaran: ${PdfLogic.why(e)}"
            } catch (e: OutOfMemoryError) {
                "Phone ki memory kam padh gayi. Kam pages ke parts try karo, ya dusre apps band karo.\n\nAtka: $stage"
            } finally {
                try {
                    held?.close()
                } catch (e: Exception) {
                    // Pehle hi band
                }
            }
            main.post {
                splitting = false
                keepAlive(false)
                loading.visibility = View.GONE
                note.visibility = View.GONE
                // App samne na ho (Back/Home dabaya) to notification se batao
                if (!inFront) {
                    notifyDone(
                        if (answer == null) "✅ ${names.size} part ban gaye. Downloads › Sahayak me save hue."
                        else "Split nahi hua: " + answer.lineSequence().first()
                    )
                }
                if (isFinishing || isDestroyed) return@post
                if (answer == null) {
                    showSplitDone(names, saved)
                } else {
                    val left = if (saved.isNotEmpty()) "\n\n${saved.size} part pehle hi ban chuke the (Downloads › Sahayak)." else ""
                    AlertDialog.Builder(this).setTitle("Split nahi hua").setMessage(answer + left).setPositiveButton("Theek hai", null).show()
                }
            }
        }
    }

    /** PDF ko Downloads/Sahayak me rakho (Android 10+ me kisi permission ki zaroorat nahi). */
    @android.annotation.TargetApi(29)
    private fun saveToDownloads(name: String, doc: PDDocument): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Sahayak")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("no file")
        try {
            val os = contentResolver.openOutputStream(uri) ?: throw IOException("no stream")
            os.use { doc.save(it) }
            contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            try {
                contentResolver.delete(uri, null, null)
            } catch (x: Exception) {
                // Adhuri file hat nahi paayi
            }
            throw e
        }
        return uri
    }

    private fun showSplitDone(names: List<String>, uris: List<Uri>) {
        val shown = names.take(6).joinToString("\n") { "• $it" } + if (names.size > 6) "\n… aur ${names.size - 6}" else ""
        AlertDialog.Builder(this)
            .setTitle("✅ ${names.size} part ban gaye")
            .setMessage("Downloads › Sahayak folder me save ho gaye:\n\n$shown")
            .setPositiveButton("Share karo") { _, _ -> shareMany(uris) }
            .setNegativeButton("Theek hai", null)
            .show()
    }

    private fun shareMany(uris: List<Uri>) {
        try {
            val send = Intent(Intent.ACTION_SEND_MULTIPLE).setType("application/pdf")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, "Parts bhejo"))
        } catch (e: Exception) {
            Toast.makeText(this, "Share nahi ho paya", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- PDF chhoti karo (size reducer) ----------

    /** Page ki photo (JPEG) aur page ka size (points me). */
    private class PagePhoto(val jpeg: ByteArray, val wPt: Int, val hPt: Int)

    /**
     * 🗜️ dabane par: tareeka aur star chuno.
     * Halka = PDF ke andar ki badi photos chhoti (text same, search chalega).
     * Zyada = har page ki photo bana ke nayi PDF (bahut chhoti, par text/search nahi).
     */
    private fun askSqueeze() {
        if (renderer == null || count <= 0) {
            Toast.makeText(this, "Pehle koi PDF kholo", Toast.LENGTH_SHORT).show()
            return
        }
        if (splitting) {
            Toast.makeText(this, "Ek kaam chal raha hai, thoda ruko", Toast.LENGTH_SHORT).show()
            return
        }
        val liteId = View.generateViewId()
        val photoId = View.generateViewId()
        val ways = RadioGroup(this).apply { orientation = LinearLayout.VERTICAL }
        ways.addView(RadioButton(this).apply {
            id = liteId
            text = "Halka: PDF ke andar ki photos chhoti. Text same rahega, search chalega."
            textSize = 15f
        })
        ways.addView(RadioButton(this).apply {
            id = photoId
            text = "Zyada: har page ki photo ban jaati hai. File bahut chhoti, par search aur text copy nahi hoga."
            textSize = 15f
        })
        ways.check(liteId)

        val goodId = View.generateViewId()
        val lessId = View.generateViewId()
        val leastId = View.generateViewId()
        val levels = RadioGroup(this).apply { orientation = LinearLayout.VERTICAL }
        levels.addView(RadioButton(this).apply {
            id = goodId
            text = "Achhi quality (thodi chhoti)"
            textSize = 15f
        })
        levels.addView(RadioButton(this).apply {
            id = lessId
            text = "Kam size (theek quality)"
            textSize = 15f
        })
        levels.addView(RadioButton(this).apply {
            id = leastId
            text = "Sabse kam size (quality kam)"
            textSize = 15f
        })
        levels.check(lessId)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
            addView(label("Abhi: ${PdfLogic.mb(sizeBytes)}, $count pages"))
            addView(label("Kaise chhoti karni hai?"))
            addView(ways)
            addView(label("Kitni chhoti?"))
            addView(levels)
            addView(label("Nayi file Downloads › Sahayak me banegi. Asli PDF waisi hi rahegi. Badi PDF me der lag sakti hai, tab tak app khuli rakho."))
        }
        AlertDialog.Builder(this)
            .setTitle("🗜️ PDF chhoti karo")
            .setView(ScrollView(this).apply { addView(body) })
            .setPositiveButton("Chhoti karo") { _, _ ->
                val level = when (levels.checkedRadioButtonId) {
                    goodId -> 0
                    leastId -> 2
                    else -> 1
                }
                runSqueeze(ways.checkedRadioButtonId == photoId, level)
            }
            .setNegativeButton("Raho", null)
            .show()
    }

    /** Badlaav/save ke liye PDF kholo: pehle phone me rakhi copy, nahi to seedha file, nahi to stream. */
    private fun loadForEdit(uri: Uri, src: File?, hold: Array<ParcelFileDescriptor?>): PDDocument {
        File(cacheDir, "pdf").mkdirs()
        fun memory() = MemoryUsageSetting.setupTempFileOnly().setTempDir(File(cacheDir, "pdf"))
        if (src != null && src.exists()) return PDDocument.load(src, memory())
        try {
            val p = contentResolver.openFileDescriptor(uri, "r")
            hold[0] = p
            if (p != null) return PDDocument.load(File("/proc/self/fd/${p.fd}"), memory())
        } catch (e: Exception) {
            try {
                hold[0]?.close()
            } catch (x: Exception) {
                // Pehle hi band
            }
            hold[0] = null
        }
        val input = contentResolver.openInputStream(uri) ?: throw IOException("file stream nahi mili")
        return input.use { PDDocument.load(it, memory()) }
    }

    /**
     * Halka tareeka: PDF ke andar ki badi photos ko chhota karke JPEG banao. Text, links sab same rehta hai.
     * Kitni photos badli, wo ginti deta hai.
     */
    private fun shrinkImages(doc: PDDocument, sq: PdfLogic.Squeeze, onPage: (Int, Int) -> Unit): Int {
        // Ek hi photo kai pages par ho to ek hi baar chhoti karo
        val done = java.util.IdentityHashMap<Any, PDImageXObject?>()
        var changed = 0
        val n = doc.numberOfPages
        for (i in 0 until n) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            onPage(i + 1, n)
            val res = doc.getPage(i).resources ?: continue
            for (name in res.getXObjectNames().toList()) {
                val x = try {
                    res.getXObject(name)
                } catch (e: Exception) {
                    null
                }
                if (x !is PDImageXObject) continue
                val key: Any = x.getCOSObject()
                val fresh: PDImageXObject? = if (done.containsKey(key)) {
                    done[key]
                } else {
                    val made = squeezeOne(doc, x, sq)
                    done[key] = made
                    if (made != null) changed++
                    made
                }
                if (fresh != null) res.put(name, fresh)
            }
        }
        return changed
    }

    /** Ek photo chhoti karo. Chhoti na ho, mask wali ho ya dikkat aaye to null (purani photo hi rahegi). */
    private fun squeezeOne(doc: PDDocument, img: PDImageXObject, sq: PdfLogic.Squeeze): PDImageXObject? {
        val dict = img.getCOSObject()
        // Paardarshi (mask) ya ulti (Decode) wali photo chhod do, warna page bigad sakta hai
        if (img.isStencil || dict.containsKey(COSName.SMASK) || dict.containsKey(COSName.MASK) || dict.containsKey(COSName.DECODE)) return null
        val old = dict.getInt(COSName.LENGTH, 0)
        // Pehle se chhoti photo (60 KB tak) ko mat chhedo
        if (old in 1..60_000) return null
        var big: Bitmap? = null
        var small: Bitmap? = null
        try {
            val b = img.getImage() ?: return null
            big = b
            val (w, h) = PdfLogic.fitSide(b.width, b.height, sq.maxSide)
            val s = if (w != b.width || h != b.height) Bitmap.createScaledBitmap(b, w, h, true) else b
            small = s
            val os = ByteArrayOutputStream()
            s.compress(Bitmap.CompressFormat.JPEG, sq.quality, os)
            val data = os.toByteArray()
            // 20% se kam ghat rahi ho to purani hi rehne do
            if (old > 0 && data.size * 10L > old * 8L) return null
            return JPEGFactory.createFromStream(doc, ByteArrayInputStream(data))
        } catch (e: OutOfMemoryError) {
            return null
        } catch (e: Exception) {
            return null
        } finally {
            val s = small
            if (s != null && s !== big) s.recycle()
            big?.recycle()
        }
    }

    /** Zyada tareeke ke liye apna alag PdfRenderer, taaki viewer band ho ya dusri PDF khule tab bhi kaam na ruke. */
    private fun openOwnRenderer(uri: Uri, src: File?, hold: Array<ParcelFileDescriptor?>): PdfRenderer {
        val p: ParcelFileDescriptor = if (src != null && src.exists()) {
            ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY)
        } else {
            contentResolver.openFileDescriptor(uri, "r") ?: throw IOException("file nahi khuli")
        }
        hold[0] = p
        return try {
            PdfRenderer(p)
        } catch (e: Exception) {
            try {
                p.close()
            } catch (x: Exception) {
                // Pehle hi band
            }
            hold[0] = null
            throw e
        }
    }

    /** Page ki photo banao (apne renderer se, ek ke baad ek). */
    private fun photoOf(r: PdfRenderer, index: Int, sq: PdfLogic.Squeeze): PagePhoto {
        return r.openPage(index).use { page ->
            val (w, h) = PdfLogic.pagePixels(page.width, page.height, sq.dpi)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val os = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, sq.quality, os)
                PagePhoto(os.toByteArray(), page.width, page.height)
            } finally {
                bmp.recycle()
            }
        }
    }

    /** Zyada tareeka: har page ki photo bana ke nayi PDF (page ka size wahi). */
    private fun buildPhotoPdf(r: PdfRenderer, pages: Int, sq: PdfLogic.Squeeze, onPage: (Int) -> Unit): PDDocument {
        File(cacheDir, "pdf").mkdirs()
        val out = PDDocument(MemoryUsageSetting.setupTempFileOnly().setTempDir(File(cacheDir, "pdf")))
        try {
            for (i in 0 until pages) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                onPage(i + 1)
                val p = photoOf(r, i, sq)
                val img = JPEGFactory.createFromStream(out, ByteArrayInputStream(p.jpeg))
                val pg = PDPage(PDRectangle(p.wPt.toFloat(), p.hPt.toFloat()))
                out.addPage(pg)
                PDPageContentStream(out, pg).use { it.drawImage(img, 0f, 0f, p.wPt.toFloat(), p.hPt.toFloat()) }
            }
            return out
        } catch (e: Throwable) {
            try {
                out.close()
            } catch (x: Exception) {
                // Pehle hi band
            }
            throw e
        }
    }

    /** Chhoti PDF Downloads/Sahayak me banao. Asli file ko haath nahi lagta. */
    private fun runSqueeze(photoMode: Boolean, level: Int) {
        val uri = source ?: return
        val src = file
        if (renderer == null) return
        if (Build.VERSION.SDK_INT < 29) {
            Toast.makeText(this, "Chhoti karne ke liye Android 10 ya naya phone chahiye", Toast.LENGTH_LONG).show()
            return
        }
        val before = sizeBytes
        val name = PdfLogic.squeezeName(title.text.toString())
        val sq = PdfLogic.squeezeLevel(level)
        splitting = true
        keepAlive(true, "PDF chhoti ho rahi hai… app band mat karo")
        loading.isIndeterminate = true
        loading.visibility = View.VISIBLE
        progress("Chhoti karna shuru ho raha hai…")
        splitter.execute {
            // Kahan atka, ye galti ke saath dikhane ke liye
            var stage = "PDF kholte time"
            val hold = arrayOfNulls<ParcelFileDescriptor>(1)
            var own: PdfRenderer? = null
            var saved: Uri? = null
            var after = -1L
            var nothing = false
            val answer: String? = try {
                PDFBoxResourceLoader.init(applicationContext)
                val doc = if (photoMode) {
                    val rr = openOwnRenderer(uri, src, hold)
                    own = rr
                    val pages = rr.pageCount
                    stage = "page ki photo banate time"
                    buildPhotoPdf(rr, pages, sq) { i ->
                        stage = "page $i ki photo banate time"
                        main.post { progress("Page $i / $pages chhoti ho rahi hai…") }
                    }
                } else {
                    loadForEdit(uri, src, hold)
                }
                try {
                    if (!photoMode) {
                        stage = "photos chhoti karte time"
                        val changed = shrinkImages(doc, sq) { i, n -> main.post { progress("Page $i / $n dekh raha hoon…") } }
                        if (changed == 0) nothing = true
                    }
                    if (!nothing) {
                        stage = "nayi file save karte time"
                        main.post { progress("Nayi file save ho rahi hai…") }
                        val u = saveToDownloads(name, doc)
                        saved = u
                        after = bytesOf(u)
                        // Kam se kam 10% chhoti na hui ho to nayi file hata do
                        if (after > 0 && !PdfLogic.worthKeeping(before, after)) {
                            try {
                                contentResolver.delete(u, null, null)
                            } catch (e: Exception) {
                                // Hat nahi paayi
                            }
                            saved = null
                            nothing = true
                        }
                    }
                } finally {
                    try {
                        doc.close()
                    } catch (e: Exception) {
                        // Pehle hi band
                    }
                }
                null
            } catch (e: InterruptedException) {
                "Beech me ruk gaya."
            } catch (e: IOException) {
                "Chhoti nahi ho paayi. PDF kharab ho sakti hai, password wali ho sakti hai, ya phone me jagah kam hai.\n\nAtka: $stage\nKaran: ${PdfLogic.why(e)}"
            } catch (e: RuntimeException) {
                "Chhoti nahi ho paayi.\n\nAtka: $stage\nKaran: ${PdfLogic.why(e)}"
            } catch (e: OutOfMemoryError) {
                "Phone ki memory kam padh gayi. Dusre apps band karo, ya 'Sabse kam size' chuno.\n\nAtka: $stage"
            } finally {
                try {
                    own?.close()
                } catch (e: Exception) {
                    // Pehle hi band
                }
                try {
                    hold[0]?.close()
                } catch (e: Exception) {
                    // Pehle hi band
                }
            }
            val madeUri = saved
            val madeSize = after
            val tooSmallGain = nothing
            main.post {
                splitting = false
                keepAlive(false)
                loading.visibility = View.GONE
                note.visibility = View.GONE
                // App samne na ho (Back/Home dabaya) to notification se batao
                if (!inFront) {
                    notifyDone(
                        when {
                            answer != null -> "Chhoti nahi ho paayi: " + answer.lineSequence().first()
                            madeUri != null && !tooSmallGain -> "✅ ${PdfLogic.shrunkLabel(before, madeSize)}. Downloads › Sahayak me save ho gayi."
                            else -> "File zyada chhoti nahi hui."
                        }
                    )
                }
                if (isFinishing || isDestroyed) return@post
                when {
                    answer != null ->
                        AlertDialog.Builder(this).setTitle("Chhoti nahi hui").setMessage(answer).setPositiveButton("Theek hai", null).show()
                    madeUri != null && !tooSmallGain -> showSqueezeDone(name, PdfLogic.shrunkLabel(before, madeSize), madeUri, photoMode)
                    else -> {
                        val b = AlertDialog.Builder(this).setTitle("File zyada chhoti nahi hui")
                        if (photoMode) {
                            b.setMessage("Is tareeke se bhi file chhoti nahi hui. Asli PDF hi rakho, ya 'Sabse kam size' try karo.")
                                .setPositiveButton("Theek hai", null)
                        } else {
                            // Halka se kuch nahi hua: ek dabaav me Zyada tareeka chalao (wahi star)
                            b.setMessage("Is PDF me badi photos nahi mili, ya wo pehle se chhoti hain.\n\nZyada tareeka try karoge? Isme har page ki photo ban jaati hai, to search aur text copy nahi hoga.")
                                .setPositiveButton("Zyada tareeka chalao") { _, _ -> runSqueeze(true, level) }
                                .setNegativeButton("Raho", null)
                        }
                        b.show()
                    }
                }
            }
        }
    }

    private fun showSqueezeDone(name: String, label: String, uri: Uri, photoMode: Boolean) {
        val warn = if (photoMode) "\n\nDhyan: isme text search aur copy nahi hoga." else ""
        AlertDialog.Builder(this)
            .setTitle("✅ PDF chhoti ho gayi")
            .setMessage("$label\n\nDownloads › Sahayak folder me save ho gayi:\n• $name$warn")
            .setPositiveButton("Share karo") { _, _ ->
                try {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/pdf")
                        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "PDF bhejo"))
                } catch (e: Exception) {
                    Toast.makeText(this, "Share nahi ho paya", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Theek hai", null)
            .show()
    }

    // ---------- Search ----------

    /** Mile hue shabdon ke dabbe is page par: (sab, abhi wala). */
    private fun marksFor(page: Int): Pair<List<PdfLogic.Box>, List<PdfLogic.Box>> {
        if (matches.isEmpty() || page >= pageChars.size) return emptyList<PdfLogic.Box>() to emptyList()
        val chars = pageChars[page]
        val all = mutableListOf<PdfLogic.Box>()
        var now = emptyList<PdfLogic.Box>()
        matches.forEachIndexed { i, m ->
            if (m.page != page) return@forEachIndexed
            val b = PdfLogic.boxes(chars, m.start, m.end)
            if (i == current) now = b else all += b
        }
        return all to now
    }

    private fun toggleSearch() {
        if (searchRow.visibility == View.VISIBLE) {
            searchRow.visibility = View.GONE
            matches = emptyList()
            adapter.notifyDataSetChanged()
            hideKeyboard()
        } else {
            searchRow.visibility = View.VISIBLE
            searchField.requestFocus()
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(searchField, InputMethodManager.SHOW_IMPLICIT)
            if (!indexDone) searchText.text = "Taiyaar ho raha hai…"
        }
    }

    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(searchField.windowToken, 0)
    }

    /** Search ke liye PDF ki ek copy (jab file seedha khuli thi). Peeche ke dhaage par, id badle to ruk jao. */
    private fun copyForIndex(uri: Uri, id: Int): File? {
        val out = File(cacheDir, "pdf/index.pdf")
        out.parentFile?.mkdirs()
        val input = contentResolver.openInputStream(uri) ?: return null
        input.use { ins ->
            out.outputStream().use { os ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    if (id != openId) return null
                    val n = ins.read(buf)
                    if (n < 0) break
                    os.write(buf, 0, n)
                }
            }
        }
        return out
    }

    /** PDF ke andar ke shabd aur unki jagah padho (peeche, page-page karke, kam memory me). */
    private fun startIndex(local: File?, uri: Uri) {
        val id = ++openId
        pageTexts.clear()
        pageChars.clear()
        indexDone = false
        indexLimited = false
        matches = emptyList()
        indexer.execute {
            try {
                PDFBoxResourceLoader.init(applicationContext)
                val f = local ?: copyForIndex(uri, id) ?: throw IOException("index copy failed")
                if (id != openId) return@execute
                // Badi PDF poori RAM me na aaye, isliye bada hissa phone ki jagah (temp file) me rakho
                val memory = MemoryUsageSetting.setupTempFileOnly().setTempDir(File(cacheDir, "pdf"))
                PDDocument.load(f, memory).use { doc ->
                    val n = doc.numberOfPages
                    for (i in 0 until n) {
                        if (id != openId) return@use
                        val pg = doc.getPage(i)
                        val box = pg.cropBox
                        val turned = pg.rotation % 180 != 0
                        val w = if (turned) box.height else box.width
                        val h = if (turned) box.width else box.height
                        val sb = StringBuilder()
                        val chars = ArrayList<PdfLogic.Box?>()
                        val stripper = object : PDFTextStripper() {
                            override fun writeString(text: String?, positions: MutableList<TextPosition>?) {
                                positions?.forEach { tp ->
                                    val u = tp.unicode ?: return@forEach
                                    val bx = PdfLogic.Box(tp.xDirAdj / w, (tp.yDirAdj - tp.heightDir) / h, (tp.xDirAdj + tp.widthDirAdj) / w, tp.yDirAdj / h)
                                    for (ch in u) {
                                        sb.append(ch)
                                        chars.add(bx)
                                    }
                                }
                            }

                            override fun writeWordSeparator() = space()
                            override fun writeLineSeparator() = space()

                            private fun space() {
                                if (sb.isNotEmpty() && sb[sb.length - 1] != ' ') {
                                    sb.append(' ')
                                    chars.add(null)
                                }
                            }
                        }
                        stripper.sortByPosition = true
                        stripper.startPage = i + 1
                        stripper.endPage = i + 1
                        try {
                            stripper.getText(doc)
                        } catch (e: Exception) {
                            // Ye page padha nahi gaya; khaali maano
                        }
                        main.post {
                            if (id != openId) return@post
                            pageTexts += sb.toString()
                            pageChars += chars
                            if (i % 25 == 24) note.takeIf { it.visibility == View.VISIBLE }?.text = "Search taiyaar ho raha hai… ${i + 1}/$n"
                            if (searchRow.visibility == View.VISIBLE && searchField.text.isNotBlank() && (i % 10 == 9 || i == n - 1)) runSearch(false)
                            else if (searchRow.visibility == View.VISIBLE && searchField.text.isBlank()) searchText.text = "Padh raha hoon ${i + 1}/$n"
                        }
                    }
                }
            } catch (e: Exception) {
                // Password ya kharab file: search nahi hoga
            } catch (e: OutOfMemoryError) {
                // Bahut badi PDF: jitne pages padh liye, utne me search chalega
                indexLimited = true
            }
            main.post {
                if (id != openId) return@post
                indexDone = true
                if (note.visibility == View.VISIBLE) showNote(if (indexLimited) "Badi PDF hai: search sirf pehle ${pageTexts.size} pages me chalega." else "Search taiyaar hai ✅")
                if (searchRow.visibility == View.VISIBLE) runSearch(false)
            }
        }
    }

    private fun runSearch(jump: Boolean) {
        val q = searchField.text.toString()
        if (q.isBlank()) {
            matches = emptyList()
            searchText.text = ""
            adapter.notifyDataSetChanged()
            return
        }
        val before = matches.getOrNull(current)
        matches = PdfLogic.find(pageTexts, q)
        current = if (before != null) matches.indexOfFirst { it.page >= before.page }.coerceAtLeast(0) else 0
        searchText.text = when {
            matches.isNotEmpty() -> PdfLogic.resultLabel(current, matches.size) + if (!indexDone) " …" else ""
            !indexDone -> "Dhoondh raha hoon ${pageTexts.size}/$count"
            pageTexts.all { it.isBlank() } -> "Is PDF mein likha hua text nahi hai (scan ki hui photo hai)"
            indexLimited -> "Nahi mila (sirf pehle ${pageTexts.size} pages dekhe)"
            else -> "Nahi mila"
        }
        adapter.notifyDataSetChanged()
        if (matches.isNotEmpty() && (jump || before == null)) show(current)
    }

    private fun step(d: Int) {
        if (matches.isEmpty()) {
            runSearch(true)
            return
        }
        current = (current + d + matches.size) % matches.size
        searchText.text = PdfLogic.resultLabel(current, matches.size)
        adapter.notifyDataSetChanged()
        show(current)
        hideKeyboard()
    }

    /** Mile hue shabd tak le jao: sahi page, aur page mein us jagah tak. */
    private fun show(i: Int) {
        val m = matches.getOrNull(i) ?: return
        val b = PdfLogic.boxes(pageChars[m.page], m.start, m.end).firstOrNull()
        val (pw, ph) = sizeOf(m.page)
        val (w, h) = PdfLogic.bitmapSize(resources.displayMetrics.widthPixels - dp(8), zoom, pw, ph)
        val top = if (b != null) (b.t * h).toInt() else 0
        list.setSelectionFromTop(m.page, -top + list.height / 3)
        if (b != null) scroller.smoothScrollTo(((b.l * w).toInt() - resources.displayMetrics.widthPixels / 3).coerceAtLeast(0), 0)
        else scroller.smoothScrollTo(0, 0)
    }

    /** Page ki tasveer, upar peele (aur abhi wale par narangi) nishaan. Na bane to "dobara try karo". */
    private inner class PageView : ImageView(this@PdfActivity) {
        @Volatile var key: String? = null
        var failed = false
            set(v) {
                field = v
                invalidate()
            }
        var marks: Pair<List<PdfLogic.Box>, List<PdfLogic.Box>> = emptyList<PdfLogic.Box>() to emptyList()
            set(v) {
                field = v
                invalidate()
            }
        private val yellow = Paint().apply { color = 0x66FFD600 }
        private val orange = Paint().apply { color = 0x88FF7A00.toInt() }
        private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1D2433.toInt()
            textSize = dp(16).toFloat()
            textAlign = Paint.Align.CENTER
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (failed) {
                canvas.drawColor(Color.WHITE)
                canvas.drawText("Ye page nahi ban paya.", width / 2f, height / 2f - dp(8), words)
                canvas.drawText("Dobara try karne ke liye yahan dabao.", width / 2f, height / 2f + dp(16), words)
                return
            }
            if (marks.first.isEmpty() && marks.second.isEmpty()) return
            val l = paddingLeft.toFloat()
            val t = paddingTop.toFloat()
            val w = (width - paddingLeft - paddingRight).toFloat()
            val h = (height - paddingTop - paddingBottom).toFloat()
            val pad = 2f
            for ((list, paint) in listOf(marks.first to yellow, marks.second to orange)) {
                for (b in list) canvas.drawRect(l + b.l * w - pad, t + b.t * h - pad, l + b.r * w + pad, t + b.b * h + pad, paint)
            }
        }
    }

    companion object {
        private const val PICK = 91
        private const val PREFS = "pdf_resume"
    }
}
