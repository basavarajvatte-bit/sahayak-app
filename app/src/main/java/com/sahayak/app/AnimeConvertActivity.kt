package com.sahayak.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import java.io.OutputStream

/**
 * Video to Anime: shorts-editor ka convert.html is phone ke WebView mein khulta hai.
 * Video phone par hi anime banta hai (WebGL filter + MediaRecorder), kuch server par nahi jaata.
 * File chunna Android ka file picker karta hai, aur bani hui video Gallery (Movies/Sahayak/Anime) mein save hoti hai.
 */
@SuppressLint("SetJavaScriptEnabled")
class AnimeConvertActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var bar: ProgressBar
    private lateinit var errorPanel: LinearLayout
    private lateinit var errorText: TextView
    private lateinit var noteText: TextView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private val bridge = SaveBridge()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF4F6FA.toInt())
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        header.addView(Button(this).apply {
            text = "← Back"
            isAllCaps = false
            setOnClickListener { goBack() }
        })
        header.addView(TextView(this).apply {
            text = "🎨 Video to Anime"
            textSize = 18f
            setTextColor(0xFF1D2433.toInt())
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(10), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        page.addView(header)

        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        page.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)))

        val content = FrameLayout(this)
        web = WebView(this).apply {
            setBackgroundColor(0xFF101014.toInt())
            addJavascriptInterface(bridge, "AnimeSaver")
            webViewClient = AnimeClient()
            webChromeClient = AnimeChrome()
            setUpWeb(this)
            setDownloadListener { url, _, contentDisposition, mimeType, _ -> onDownload(url, contentDisposition, mimeType) }
        }
        content.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        errorPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(20), dp(20), dp(20))
            visibility = View.GONE
        }
        errorText = TextView(this).apply {
            textSize = 16f
            setTextColor(0xFF1D2433.toInt())
            gravity = Gravity.CENTER
        }
        errorPanel.addView(errorText)
        errorPanel.addView(Button(this).apply {
            text = "Try again"
            isAllCaps = false
            setOnClickListener { load() }
        })
        content.addView(errorPanel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        page.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        noteText = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF1D2433.toInt())
            setPadding(dp(12), dp(6), dp(12), dp(10))
            visibility = View.GONE
        }
        page.addView(noteText)
        setContentView(page)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) WebView.setWebContentsDebuggingEnabled(true)
        }
        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) load()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setUpWeb(view: WebView) {
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
        }
    }

    private fun online(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun load() {
        errorPanel.visibility = View.GONE
        web.visibility = View.VISIBLE
        if (!online()) {
            showError("No internet connection. Video to Anime needs internet only to open its page; the video itself is converted on this phone.")
            return
        }
        bar.visibility = View.VISIBLE
        web.loadUrl(CONVERTER_URL)
    }

    private fun showError(message: String) {
        bar.visibility = View.GONE
        web.visibility = View.GONE
        errorText.text = message
        errorPanel.visibility = View.VISIBLE
    }

    private fun note(message: String, error: Boolean = false) {
        runOnUiThread {
            noteText.text = message
            noteText.setTextColor(if (error) 0xFFB3261E.toInt() else 0xFF1D5E2E.toInt())
            noteText.visibility = View.VISIBLE
        }
    }

    private fun toast(message: String) {
        runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
    }

    private fun goBack() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        goBack()
    }

    override fun onPause() {
        if (::web.isInitialized) web.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::web.isInitialized) web.onResume()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::web.isInitialized) web.saveState(outState)
    }

    override fun onDestroy() {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        bridge.cancel()
        if (::web.isInitialized) {
            web.stopLoading()
            web.loadUrl("about:blank")
            web.removeJavascriptInterface("AnimeSaver")
            web.destroy()
        }
        super.onDestroy()
    }

    /** Page ke andar hi rehna hai; bahar ke link phone ke browser mein khulte hain. */
    private inner class AnimeClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            if (uri.host == CONVERTER_HOST) return false
            return openOutside(uri)
        }

        override fun onPageFinished(view: WebView, url: String) {
            bar.visibility = View.GONE
            // Download button ek blob: link banata hai. Android WebView use seedha save nahi kar sakta,
            // isliye page mein chhota shim lagate hain jo blob ko tukdon mein app ko deta hai.
            view.evaluateJavascript(SHIM_JS, null)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            showError("Page could not load (" + (error.description ?: "network problem") + "). Check the internet connection and try again.")
        }

        @Deprecated("Deprecated in Java")
        override fun onReceivedError(view: WebView, errorCode: Int, description: String, failingUrl: String) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) showError("Page could not load (" + description + "). Check the internet connection and try again.")
        }
    }

    private fun openOutside(uri: Uri): Boolean {
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            true
        } catch (e: Exception) {
            toast("No app on this phone can open this link.")
            true
        }
    }

    /** <input type="file"> -> Android ka video picker. */
    private inner class AnimeChrome : WebChromeClient() {
        override fun onShowFileChooser(
            webView: WebView?,
            callback: ValueCallback<Array<Uri>>?,
            params: FileChooserParams?
        ): Boolean {
            filePathCallback?.onReceiveValue(null)
            filePathCallback = callback
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "video/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
            }
            return try {
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQ_PICK_VIDEO)
                true
            } catch (e: ActivityNotFoundException) {
                filePathCallback = null
                callback?.onReceiveValue(null)
                toast("No video picker found on this phone.")
                false
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQ_PICK_VIDEO) {
            super.onActivityResult(requestCode, resultCode, data)
            return
        }
        val callback = filePathCallback
        filePathCallback = null
        if (callback == null) return
        if (resultCode != RESULT_OK || data == null) {
            callback.onReceiveValue(null)
            return
        }
        val picked = data.clipData
        val uris: Array<Uri>? = when {
            picked != null && picked.itemCount > 0 -> (0 until picked.itemCount).mapNotNull { picked.getItemAt(it).uri }.toTypedArray()
            data.data != null -> arrayOf(data.data!!)
            else -> null
        }
        callback.onReceiveValue(uris?.takeIf { it.isNotEmpty() })
    }

    /** Page ke normal (http/https) download link ke liye. Blob wale shim se aate hain. */
    private fun onDownload(url: String, contentDisposition: String?, mimeType: String?) {
        if (url.startsWith("blob:")) {
            val name = safeName(URLUtil.guessFileName(url, contentDisposition, mimeType))
            web.evaluateJavascript("window.__sahayakSaveBlob && window.__sahayakSaveBlob(" + jsString(url) + "," + jsString(name) + ")", null)
            return
        }
        if (!url.startsWith("http")) {
            openOutside(Uri.parse(url))
            return
        }
        try {
            val name = safeName(URLUtil.guessFileName(url, contentDisposition, mimeType))
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimeType)
                setTitle(name)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Sahayak/" + name)
                } else {
                    setDestinationInExternalFilesDir(this@AnimeConvertActivity, Environment.DIRECTORY_DOWNLOADS, name)
                }
            }
            (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            toast("Download started: " + name)
        } catch (e: Exception) {
            toast("Download did not start: " + (e.message ?: "unknown problem"))
        }
    }

    /**
     * WebView ka blob: download -> app ka file. Page blob ka data tukdon (base64) mein bhejta hai,
     * yahan wo seedha Gallery ke pending file mein likha jaata hai.
     */
    inner class SaveBridge {
        private var out: OutputStream? = null
        private var target: Uri? = null
        private var broken = false

        @JavascriptInterface
        @Synchronized
        fun begin(fileName: String, mimeType: String) {
            discard(true)
            try {
                val clean = safeName(fileName)
                val mime = if (mimeType.isNullOrBlank()) "video/webm" else mimeType
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, clean)
                    put(MediaStore.Video.Media.MIME_TYPE, mime)
                    put(MediaStore.Video.Media.RELATIVE_PATH, SAVE_FOLDER)
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("Gallery did not accept the video")
                target = uri
                out = contentResolver.openOutputStream(uri) ?: throw IOException("The video file could not be opened")
                broken = false
                note("Saving the anime video...")
            } catch (e: Exception) {
                broken = true
                note("Video could not be saved: " + (e.message ?: "unknown problem"), true)
            }
        }

        @JavascriptInterface
        @Synchronized
        fun chunk(base64: String) {
            if (broken) return
            try {
                val stream = out ?: throw IOException("No file is open for saving")
                stream.write(Base64.decode(base64, Base64.DEFAULT))
            } catch (e: Exception) {
                broken = true
                note("Video could not be saved: " + (e.message ?: "unknown problem"), true)
                discard(true)
            }
        }

        @JavascriptInterface
        @Synchronized
        fun end() {
            if (broken) {
                discard(true)
                return
            }
            try {
                out?.flush()
                out?.close()
            } catch (e: Exception) {
                note("Video could not be saved: " + (e.message ?: "unknown problem"), true)
                discard(true)
                return
            }
            out = null
            val uri = target ?: return
            target = null
            try {
                contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                note("Anime video saved in Gallery, Movies/Sahayak/Anime")
            } catch (e: Exception) {
                note("Video could not be saved: " + (e.message ?: "unknown problem"), true)
            }
        }

        @JavascriptInterface
        @Synchronized
        fun fail(message: String) {
            note("Video could not be saved: " + message, true)
            discard(true)
        }

        @Synchronized
        fun cancel() {
            discard(true)
        }

        private fun discard(delete: Boolean) {
            try {
                out?.close()
            } catch (e: Exception) {
                // file band karne mein problem ho to bhi aage badhna hai
            }
            out = null
            val uri = target
            target = null
            if (delete && uri != null) {
                try {
                    contentResolver.delete(uri, null, null)
                } catch (e: Exception) {
                    // rehne do: adhuri file gallery mein dikhegi nahi (pending)
                }
            }
        }
    }

    companion object {
        private const val CONVERTER_URL = "https://basavarajvatte-bit.github.io/shorts-editor/convert.html"
        private const val CONVERTER_HOST = "basavarajvatte-bit.github.io"
        private const val SAVE_FOLDER = "Movies/Sahayak/Anime"
        private const val REQ_PICK_VIDEO = 7301

        fun safeName(raw: String?): String {
            val name = (raw ?: "").trim().replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.', '_')
            if (name.isEmpty()) return "anime.webm"
            val dot = name.lastIndexOf('.')
            val base = (if (dot > 0) name.substring(0, dot) else name).ifEmpty { "anime" }
            val ext = if (dot > 0) name.substring(dot).take(12) else ".webm"
            return base.take(80 - ext.length) + ext
        }

        private fun jsString(text: String): String {
            val escaped = text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ").replace("\r", " ")
            return "'" + escaped + "'"
        }

        /** Page mein lagane wala chhota shim: blob download ko app ke paas bhejta hai. */
        const val SHIM_JS = """
(function () {
  if (window.__sahayakSaveReady) return;
  window.__sahayakSaveReady = true;
  function save(url, name) {
    var bridge = window.AnimeSaver;
    if (!bridge) return;
    fetch(url).then(function (r) { return r.blob(); }).then(function (blob) {
      bridge.begin(name || 'anime.webm', blob.type || 'video/webm');
      var step = 384 * 1024;
      var start = 0;
      function next() {
        if (start >= blob.size) { bridge.end(); return; }
        var slice = blob.slice(start, start + step);
        start += step;
        var reader = new FileReader();
        reader.onload = function () {
          var text = String(reader.result || '');
          var comma = text.indexOf(',');
          bridge.chunk(comma >= 0 ? text.slice(comma + 1) : '');
          next();
        };
        reader.onerror = function () { bridge.fail('The finished video could not be read.'); };
        reader.readAsDataURL(slice);
      }
      next();
    }).catch(function (e) { bridge.fail(String((e && e.message) || e)); });
  }
  window.__sahayakSaveBlob = save;
  var realClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    var href = this.getAttribute('href') || '';
    if (href.indexOf('blob:') === 0 && this.hasAttribute('download')) {
      save(href, this.getAttribute('download'));
      return;
    }
    return realClick.apply(this, arguments);
  };
  document.addEventListener('click', function (event) {
    var el = event.target;
    var a = el && el.closest ? el.closest('a[download]') : null;
    if (!a) return;
    var href = a.getAttribute('href') || '';
    if (href.indexOf('blob:') !== 0) return;
    event.preventDefault();
    save(href, a.getAttribute('download'));
  }, true);
})();
"""
    }
}
