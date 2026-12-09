package be.maikel.cardvault

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity() {
    companion object { const val TAG = "CardVault"; const val REQ_CAMERA = 1; const val REQ_GALLERY = 2 }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var ui: WebView
    private lateinit var scraper: Scraper
    private lateinit var userAgent: String
    private var overlay: LinearLayout? = null
    private var pendingScanId: String? = null
    private var photoUri: Uri? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WebView.setWebContentsDebuggingEnabled(true)
        // On se présente comme le Chrome normal du téléphone (sans la mention « WebView »).
        userAgent = WebSettings.getDefaultUserAgent(this)
            .replace("; wv", "")
            .replace(Regex("Version/\\d+\\.\\d+ "), "")
        CookieManager.getInstance().setAcceptCookie(true)

        root = FrameLayout(this)
        scraper = Scraper(this, userAgent) { log("[web] $it") }
        CookieManager.getInstance().setAcceptThirdPartyCookies(scraper.web, true)
        // Le navigateur caché est sous l'interface : il a une vraie taille d'écran mais reste invisible.
        root.addView(scraper.web, FrameLayout.LayoutParams(-1, -1))

        ui = WebView(this)
        ui.setBackgroundColor(Color.parseColor("#0E1116"))
        ui.settings.javaScriptEnabled = true
        ui.settings.domStorageEnabled = true
        ui.settings.allowFileAccess = true
        ui.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                Log.i(TAG, "js: ${m.message()}"); return true
            }
        }
        ui.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                if (url.startsWith("http")) { openPage(url); return true }
                return false
            }
        }
        ui.addJavascriptInterface(Bridge(), "Native")
        root.addView(ui, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        ui.loadUrl("file:///android_asset/index.html")
    }

    private fun log(s: String) = Log.i(TAG, s)

    private fun reply(id: String, json: String) {
        main.post { ui.evaluateJavascript("window.__native(${JSONObject.quote(id)}, ${JSONObject.quote(json)})", null) }
    }

    inner class Bridge {
        @JavascriptInterface fun fetch(id: String, url: String, script: String, timeoutMs: Int) {
            main.post { scraper.fetch(url, script, timeoutMs.toLong()) { reply(id, it) } }
        }

        @JavascriptInterface fun http(id: String, url: String) {
            thread {
                val out = JSONObject()
                try {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 10000; c.readTimeout = 10000
                    c.setRequestProperty("User-Agent", userAgent)
                    out.put("status", c.responseCode)
                    out.put("body", c.inputStream.bufferedReader().readText())
                } catch (e: Exception) { out.put("err", e.toString()) }
                reply(id, out.toString())
            }
        }

        @JavascriptInterface fun scan(id: String, gallery: Boolean) { main.post { startScan(id, gallery) } }
        @JavascriptInterface fun openPage(url: String) { main.post { this@MainActivity.openPage(url) } }
        @JavascriptInterface fun log(msg: String) { this@MainActivity.log("ui: $msg") }

        @JavascriptInterface fun share(text: String) {
            main.post {
                val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                startActivity(Intent.createChooser(i, "Sauvegarde CardVault"))
            }
        }

        /** Options de lancement (utilisées par les tests automatiques). */
        @JavascriptInterface fun startArgs(): String {
            val o = JSONObject()
            for (k in listOf("screen", "selftest", "demo")) intent.getStringExtra(k)?.let { o.put(k, it) }
            return o.toString()
        }
    }

    // ---------- Scan photo + lecture du texte ----------

    private fun startScan(id: String, gallery: Boolean) {
        pendingScanId = id
        try {
            if (gallery) {
                startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), REQ_GALLERY)
            } else {
                val cv = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "cardvault_${System.currentTimeMillis()}.jpg")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CardVault")
                }
                photoUri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, photoUri)
                startActivityForResult(i, REQ_CAMERA)
            }
        } catch (e: Exception) {
            reply(id, JSONObject().put("err", "Impossible d'ouvrir l'appareil photo : ${e.message}").toString())
            pendingScanId = null
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val id = pendingScanId ?: return
        pendingScanId = null
        val uri: Uri? = if (requestCode == REQ_CAMERA) photoUri else data?.data
        val temp = if (requestCode == REQ_CAMERA) photoUri else null
        photoUri = null
        if (resultCode != RESULT_OK || uri == null) {
            temp?.let { runCatching { contentResolver.delete(it, null, null) } }
            reply(id, JSONObject().put("cancel", true).toString()); return
        }
        try {
            val img = InputImage.fromFilePath(this, uri)
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(img)
                .addOnSuccessListener { text ->
                    val lines = JSONArray()
                    for (b in text.textBlocks) for (l in b.lines) {
                        val box = l.boundingBox
                        lines.put(JSONObject().put("t", l.text).put("h", box?.height() ?: 0).put("y", box?.top ?: 0))
                    }
                    log("OCR: ${lines.length()} lignes")
                    reply(id, JSONObject().put("lines", lines).put("w", img.width).put("hgt", img.height).toString())
                }
                .addOnFailureListener { e -> reply(id, JSONObject().put("err", "Lecture du texte impossible : ${e.message}").toString()) }
                .addOnCompleteListener { temp?.let { runCatching { contentResolver.delete(it, null, null) } } }
        } catch (e: Exception) {
            temp?.let { runCatching { contentResolver.delete(it, null, null) } }
            reply(id, JSONObject().put("err", "Photo illisible : ${e.message}").toString())
        }
    }

    // ---------- Page visible (pour vérifier une source ou passer un contrôle anti-robot) ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun openPage(url: String) {
        closeOverlay()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#0E1116")) }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(24, 12, 12, 12) }
        val title = TextView(this).apply { text = url; setTextColor(Color.parseColor("#9AA4B2")); textSize = 12f; maxLines = 1 }
        val close = Button(this).apply { text = "Fermer"; setOnClickListener { closeOverlay() } }
        bar.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(close)
        val w = WebView(this)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.userAgentString = userAgent
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, u: String) { title.text = view.title ?: u }
        }
        box.addView(bar, LinearLayout.LayoutParams(-1, -2))
        box.addView(w, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        overlay = box
        w.loadUrl(url)
    }

    private fun closeOverlay(): Boolean {
        val o = overlay ?: return false
        CookieManager.getInstance().flush()
        root.removeView(o); overlay = null
        return true
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (closeOverlay()) return
        ui.evaluateJavascript("(window.onBack&&window.onBack())?'1':'0'") { v ->
            if (v != "\"1\"") finish()
        }
    }

    override fun onPause() { super.onPause(); CookieManager.getInstance().flush() }
}
