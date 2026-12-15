package ru.raspis.app.diary

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * Вход в ЭД СПб через Госуслуги прямо на их страницах (WebView).
 * Логин и пароль вводятся на сайте Госуслуг, приложение их не видит.
 * После входа забираем только cookie X-JWT-Token сайта дневника.
 */
class DiaryLoginActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var done = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Вход через Госуслуги"
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.removeAllCookies(null)

        val root = FrameLayout(this)
        web = WebView(this)
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true }
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(progress, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 12))
        setContentView(root)
        root.fitsSystemWindows = true

        cm.setAcceptThirdPartyCookies(web, true)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
        }
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                progress.visibility = android.view.View.VISIBLE
                check(url)
            }

            override fun onPageFinished(view: WebView, url: String) {
                progress.visibility = android.view.View.GONE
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
        web.loadUrl(DiaryApi.LOGIN_URL)
    }

    private fun check(url: String) {
        if (done || !url.contains("petersburgedu.ru")) return
        val cookies = CookieManager.getInstance().getCookie(DiaryApi.BASE) ?: return
        val token = cookies.split(';').map { it.trim() }
            .firstOrNull { it.startsWith(DiaryApi.COOKIE + "=") }
            ?.substringAfter('=')?.takeIf { it.startsWith("eyJ") } ?: return
        done = true
        lifecycleScope.launch {
            val err = DiarySync.onLoggedIn(applicationContext, token)
            Toast.makeText(applicationContext, err ?: "Дневник подключён", Toast.LENGTH_LONG).show()
            CookieManager.getInstance().removeAllCookies(null)
            finish()
        }
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}
