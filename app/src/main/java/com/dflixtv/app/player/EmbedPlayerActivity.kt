package com.dflixtv.app.player

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dflixtv.app.data.EmbedProviders

/**
 * Full-screen WebView player for BDFLIX (TMDB-sourced) titles, whose video lives
 * on third-party embed servers rather than as direct dflix.live files.
 * Server 1–4 buttons along the top switch provider without leaving the title.
 */
class EmbedPlayerActivity : Activity() {

    private lateinit var webView: WebView
    private val serverButtons = mutableListOf<Button>()
    private var server = 0

    private var tmdbId = 0L
    private var kind: String? = null
    private var season = 1
    private var episode = 1

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tmdbId = intent.getLongExtra(EXTRA_TMDB_ID, 0L)
        kind = intent.getStringExtra(EXTRA_KIND)
        season = intent.getIntExtra(EXTRA_SEASON, 1)
        episode = intent.getIntExtra(EXTRA_EPISODE, 1)
        server = intent.getIntExtra(EXTRA_SERVER, 0).coerceIn(0, 3)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#111111"))
            setPadding(24, 10, 24, 10)
        }
        val title = TextView(this).apply {
            text = intent.getStringExtra(EXTRA_TITLE) ?: "BDFLIX Player"
            setTextColor(Color.WHITE)
            textSize = 16f
            maxLines = 1
        }
        topBar.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        EmbedProviders.labels.forEachIndexed { index, label ->
            val button = Button(this, null, android.R.style.Widget_Material_Button).apply {
                text = label
                textSize = 13f
                setOnClickListener {
                    server = index
                    refreshServerButtons()
                    loadCurrent()
                }
            }
            serverButtons += button
            topBar.addView(button)
        }
        root.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        webView = WebView(this).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
                cacheMode = WebSettings.LOAD_DEFAULT
            }
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            setBackgroundColor(Color.BLACK)
        }
        root.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        refreshServerButtons()
        loadCurrent()
        webView.requestFocus()
    }

    private fun refreshServerButtons() {
        serverButtons.forEachIndexed { index, button ->
            val selected = index == server
            button.setBackgroundColor(Color.parseColor(if (selected) "#E50914" else "#2A2A2A"))
            button.setTextColor(Color.WHITE)
        }
    }

    private fun loadCurrent() {
        webView.loadUrl(EmbedProviders.url(server, tmdbId, kind, season, episode))
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else finish()
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.loadUrl("about:blank")
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_TMDB_ID = "tmdb_id"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_SEASON = "season"
        private const val EXTRA_EPISODE = "episode"
        private const val EXTRA_SERVER = "server"
        private const val EXTRA_TITLE = "title"

        fun start(context: Context, tmdbId: Long, kind: String?, season: Int = 1, episode: Int = 1, server: Int = 0, title: String? = null) {
            context.startActivity(
                Intent(context, EmbedPlayerActivity::class.java).apply {
                    putExtra(EXTRA_TMDB_ID, tmdbId)
                    putExtra(EXTRA_KIND, kind)
                    putExtra(EXTRA_SEASON, season)
                    putExtra(EXTRA_EPISODE, episode)
                    putExtra(EXTRA_SERVER, server)
                    putExtra(EXTRA_TITLE, title)
                }
            )
        }
    }
}
