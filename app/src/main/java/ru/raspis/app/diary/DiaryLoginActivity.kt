package ru.raspis.app.diary

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.launch
import java.util.Collections

/**
 * Вход в дневник через Госуслуги прямо на их страницах (WebView).
 * Логин и пароль вводятся на сайте Госуслуг, приложение их не видит.
 * ЭД СПб: после входа забираем только cookie X-JWT-Token сайта дневника.
 * «Моя школа»: запоминаем cookie сессии gosuslugi.ru и запросы сайта к дневнику, пока ты его листаешь.
 */
class DiaryLoginActivity : ComponentActivity() {
    companion object {
        const val EXTRA_SOURCE = "source"
        fun intent(ctx: Context, source: String) = Intent(ctx, DiaryLoginActivity::class.java).putExtra(EXTRA_SOURCE, source)

        private const val HOOK = """
(function(){ if (window.__rsp) return; window.__rsp = 1;
 function want(u){ return u && String(u).indexOf('/api/myschool/') >= 0; }
 function send(u, b, t){ try { RaspisBridge.capture(String(u), typeof b === 'string' ? b : '', t || ''); } catch (e) {} }
 var of = window.fetch;
 if (of) { window.fetch = function(input, init){
   var u = (typeof input === 'string') ? input : (input && input.url); var b = init && init.body;
   return of.apply(this, arguments).then(function(r){ try { if (want(u)) r.clone().text().then(function(t){ send(u, b, t); }); } catch (e) {} return r; });
 }; }
 var oo = XMLHttpRequest.prototype.open, os = XMLHttpRequest.prototype.send;
 XMLHttpRequest.prototype.open = function(m, u){ this.__u = u; return oo.apply(this, arguments); };
 XMLHttpRequest.prototype.send = function(b){ var x = this;
   if (want(x.__u)) x.addEventListener('load', function(){ send(x.__u, b, x.responseText); });
   return os.apply(this, arguments); };
})();
"""
    }

    private lateinit var web: WebView
    private var done = false
    private val source by lazy { intent.getStringExtra(EXTRA_SOURCE) ?: DiarySync.SRC_SPB }
    private val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val responses: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private lateinit var hint: TextView
    private lateinit var doneBtn: Button

    inner class Bridge {
        @JavascriptInterface
        fun capture(url: String, body: String, text: String) {
            if (!url.contains("/api/myschool/")) return
            if (url.contains("datamart") && body.startsWith("[") && body.length < 200_000) {
                if (requests.none { it == body }) requests += body
            }
            if (text.length in 2..3_000_000 && (text.contains("obj_type") || url.contains("datamart"))) {
                if (responses.size > 40) responses.removeAt(0)
                responses += text
            }
            runOnUiThread { updateHint() }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.removeAllCookies(null)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; setBackgroundColor(Color.BLACK) }
        val frame = FrameLayout(this)
        web = WebView(this)
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true }
        frame.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(progress, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 12))
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        if (source == DiarySync.SRC_MYSCHOOL) {
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(32, 20, 24, 20); setBackgroundColor(Color.parseColor("#111111"))
            }
            hint = TextView(this).apply { setTextColor(Color.WHITE); textSize = 13f }
            doneBtn = Button(this).apply { text = "Готово"; setOnClickListener { finishMySchool() } }
            bar.addView(hint, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            bar.addView(doneBtn)
            root.addView(bar)
            updateHint()
        }
        setContentView(root)

        cm.setAcceptThirdPartyCookies(web, true)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
        }
        if (source == DiarySync.SRC_MYSCHOOL) {
            web.addJavascriptInterface(Bridge(), "RaspisBridge")
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(web, HOOK, setOf("https://www.gosuslugi.ru"))
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                progress.visibility = View.VISIBLE
                if (source == DiarySync.SRC_MYSCHOOL && url.startsWith(MySchoolApi.HOST)) view.evaluateJavascript(HOOK, null)
                check(url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                progress.visibility = View.GONE
                if (source == DiarySync.SRC_MYSCHOOL && url.startsWith(MySchoolApi.HOST)) view.evaluateJavascript(HOOK, null)
                check(url)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme ?: return false
                return scheme != "http" && scheme != "https" // intent:// и т.п. не открываем
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })
        title = if (source == DiarySync.SRC_MYSCHOOL) "«Моя школа» через Госуслуги" else "ЭД СПб через Госуслуги"
        web.loadUrl(if (source == DiarySync.SRC_MYSCHOOL) MySchoolApi.LOGIN_URL else DiaryApi.LOGIN_URL)
    }

    private fun mySchoolCookies(): String? =
        CookieManager.getInstance().getCookie(MySchoolApi.HOST)?.takeIf { it.contains("acc_t=") }

    private fun updateHint() {
        if (source != DiarySync.SRC_MYSCHOOL || !::hint.isInitialized) return
        val logged = mySchoolCookies() != null
        hint.text = when {
            !logged -> "Войди через Госуслуги. Пароль вводится только на их странице."
            requests.isEmpty() -> "Открой «Дневник» и «Домашние задания» — я запомню, откуда брать данные."
            else -> "Данные получены ✓ Можно полистать ещё неделю-другую или нажать «Готово»."
        }
        doneBtn.isEnabled = logged
    }

    private fun check(url: String) {
        if (source == DiarySync.SRC_MYSCHOOL) { updateHint(); return }
        if (done || !url.contains("petersburgedu.ru")) return
        val cookies = CookieManager.getInstance().getCookie(DiaryApi.BASE) ?: return
        val token = cookies.split(';').map { it.trim() }
            .firstOrNull { it.startsWith(DiaryApi.COOKIE + "=") }
            ?.substringAfter('=')?.takeIf { it.startsWith("eyJ") } ?: return
        if (!DiaryApi.looksLoggedIn(token)) return // гостевой токен до входа — ждём настоящий
        ru.raspis.app.report.BugReport.log(this, "ЭД СПб: вход, токен получен")
        done = true
        lifecycleScope.launch {
            val err = DiarySync.onLoggedIn(applicationContext, token)
            Toast.makeText(applicationContext, err ?: "Дневник подключён", Toast.LENGTH_LONG).show()
            CookieManager.getInstance().removeAllCookies(null)
            finish()
        }
    }

    private fun finishMySchool() {
        if (done) return
        val cookies = mySchoolCookies() ?: return
        done = true
        doneBtn.isEnabled = false
        hint.text = "Синхронизирую…"
        val req = requests.toList()
        val res = responses.toList()
        ru.raspis.app.report.BugReport.log(this, "Моя школа: вход, перехвачено запросов ${req.size}, ответов ${res.size}, hook=${WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)}")
        lifecycleScope.launch {
            val err = DiarySync.onMySchoolLoggedIn(applicationContext, cookies, req, res)
            Toast.makeText(applicationContext, err ?: "«Моя школа» подключена", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}
