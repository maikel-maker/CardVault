package be.maikel.cardvault

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Navigateur caché qui ouvre une page comme un vrai Chrome sur ton téléphone,
 * puis lance un petit script de lecture dans la page.
 *
 * Contrat du script : une fonction JS qui renvoie
 *  - null            → pas encore prêt, on réessaie un peu plus tard
 *  - {go: "url"}     → aller sur une autre page et continuer
 *  - n'importe quel autre objet → c'est le résultat
 * Les jobs passent un par un, pour rester discret vis-à-vis des sites.
 */
@SuppressLint("SetJavaScriptEnabled")
class Scraper(context: Context, private val userAgent: String, private val log: (String) -> Unit) {

    private class Job(val url: String, val script: String, val timeoutMs: Long, val done: (String) -> Unit)

    val web: WebView = WebView(context)
    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<Job>()
    private var current: Job? = null
    private var started = 0L
    private var hops = 0
    private var token = 0
    private var lastUrl = ""

    init {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = false
            blockNetworkImage = true
            userAgentString = userAgent
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = false
        }
    }

    fun fetch(url: String, script: String, timeoutMs: Long, done: (String) -> Unit) {
        queue.addLast(Job(url, script, timeoutMs, done))
        if (current == null) next()
    }

    private fun next() {
        val job = queue.removeFirstOrNull() ?: run { current = null; web.loadUrl("about:blank"); return }
        current = job
        started = System.currentTimeMillis()
        hops = 0
        open(job.url)
    }

    private fun open(url: String) {
        val my = ++token
        lastUrl = url
        log("ouvre $url")
        web.loadUrl(url)
        main.postDelayed({ poll(my) }, 2500)
    }

    private fun finish(result: String) {
        val job = current ?: return
        token++
        current = null
        job.done(result)
        // Petite pause entre deux pages : on ne martèle pas les sites.
        main.postDelayed({ if (current == null) next() }, 900)
    }

    private fun poll(my: Int) {
        val job = current ?: return
        if (my != token) return
        if (System.currentTimeMillis() - started > job.timeoutMs) {
            // Avant d'abandonner, on note le titre de la page pour savoir si c'est un blocage.
            web.evaluateJavascript("(function(){return JSON.stringify({t:document.title,u:location.href,x:(document.body?document.body.innerText:'').slice(0,300)})})()") { v ->
                val info = decode(v)
                val o = JSONObject()
                o.put("err", "timeout")
                try {
                    val i = JSONObject(info ?: "{}")
                    o.put("title", i.optString("t")); o.put("url", i.optString("u")); o.put("text", i.optString("x"))
                } catch (_: Exception) { o.put("url", lastUrl) }
                if (my == token) finish(o.toString())
            }
            return
        }
        val wrapped = "(function(){try{var f=(${job.script});var r=f();return r==null?null:JSON.stringify(r)}catch(e){return JSON.stringify({err:'script: '+e})}})()"
        web.evaluateJavascript(wrapped) { v ->
            if (my != token) return@evaluateJavascript
            val s = decode(v)
            if (s == null) { main.postDelayed({ poll(my) }, 1200); return@evaluateJavascript }
            try {
                val o = JSONObject(s)
                val go = o.optString("go", "")
                if (go.isNotEmpty() && hops < 3) { hops++; open(go); return@evaluateJavascript }
            } catch (_: Exception) {}
            finish(s)
        }
    }

    private fun decode(v: String?): String? {
        if (v == null || v == "null" || v.isEmpty()) return null
        return try { JSONTokener(v).nextValue() as? String } catch (_: Exception) { null }
    }
}
