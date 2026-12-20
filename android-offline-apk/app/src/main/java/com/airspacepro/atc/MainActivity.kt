package com.airspacepro.atc

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentCallbacks2
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        private const val APP_ENTRY_URL = "https://appassets.androidplatform.net/assets/www/index.html"
        private const val REQ_RECORD_AUDIO = 1001
        private const val BG_COLOR_HEX = "#02050d"
    }

    private var webView: WebView? = null
    private lateinit var assetLoader: WebViewAssetLoader
    private var pendingWebPermissionRequest: PermissionRequest? = null
    private var appReady = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null

    @Volatile
    private var ttsReady = false

    @Volatile
    private var activeUtteranceId: String? = null

    @Volatile
    private var activeTestUtteranceId: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition { !appReady }

        super.onCreate(savedInstanceState)

        volumeControlStream = AudioManager.STREAM_MUSIC
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        val wv = WebView(this).apply {
            setBackgroundColor(Color.parseColor(BG_COLOR_HEX))
            overScrollMode = View.OVER_SCROLL_NEVER
            isHorizontalScrollBarEnabled = false
            isVerticalScrollBarEnabled = false
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }
        webView = wv

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = true
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }

        val ttsBridge = AndroidTtsBridge(
            mainHandler = mainHandler,
            ttsProvider = { tts },
            isReadyProvider = { ttsReady },
            dispatchEvent = ::dispatchTtsEvent,
            onActiveUtteranceChanged = { id, isTest ->
                activeUtteranceId = id
                if (isTest) activeTestUtteranceId = id
            },
            onStopTestOnly = { testUttId ->
                val current = activeUtteranceId
                val currentTest = activeTestUtteranceId
                val matchesTest = (!testUttId.isNullOrEmpty() && testUttId == current) ||
                    (currentTest != null && currentTest == current)
                activeTestUtteranceId = null
                if (matchesTest) {
                    activeUtteranceId = null
                    try {
                        tts?.stop()
                    } catch (_: Exception) {
                    }
                }
            }
        )
        wv.addJavascriptInterface(ttsBridge, "AndroidOfflineTts")

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest
            ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

            @Suppress("OVERRIDE_DEPRECATION")
            override fun shouldInterceptRequest(
                view: WebView?,
                url: String
            ): WebResourceResponse? = assetLoader.shouldInterceptRequest(Uri.parse(url))

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                appReady = true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                appReady = true
                if (ttsReady) {
                    notifyWebViewTtsReady()
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val resources = request.resources ?: emptyArray()
                    val wantsAudio = resources.any { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }
                    if (!wantsAudio) {
                        request.deny()
                        return@runOnUiThread
                    }
                    if (ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                    ) {
                        request.grant(resources)
                    } else {
                        pendingWebPermissionRequest = request
                        ActivityCompat.requestPermissions(
                            this@MainActivity,
                            arrayOf(Manifest.permission.RECORD_AUDIO),
                            REQ_RECORD_AUDIO
                        )
                    }
                }
            }
        }

        // Fail-safe so splash screen never hangs on slow devices
        mainHandler.postDelayed({ appReady = true }, 1800)

        initOfflineTts()
        setContentView(wv)
        hideSystemUi()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val currentWv = webView
                if (currentWv != null && currentWv.canGoBack()) {
                    currentWv.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        if (savedInstanceState != null) {
            wv.restoreState(savedInstanceState)
            appReady = true
        } else {
            wv.loadUrl(APP_ENTRY_URL)
        }
    }

    private fun initOfflineTts() {
        try {
            tts = TextToSpeech(applicationContext) { status ->
                val engine = tts
                if (status == TextToSpeech.SUCCESS && engine != null) {
                    try {
                        engine.language = Locale.US
                    } catch (_: Exception) {
                    }
                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            dispatchTtsEvent("start", utteranceId)
                        }

                        override fun onDone(utteranceId: String?) {
                            clearMatchingUtterance(utteranceId)
                            dispatchTtsEvent("done", utteranceId)
                        }

                        @Suppress("OVERRIDE_DEPRECATION")
                        override fun onError(utteranceId: String?) {
                            clearMatchingUtterance(utteranceId)
                            dispatchTtsEvent("error", utteranceId)
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            clearMatchingUtterance(utteranceId)
                            dispatchTtsEvent("error", utteranceId)
                        }

                        override fun onStop(utteranceId: String?, interrupted: Boolean) {
                            clearMatchingUtterance(utteranceId)
                            dispatchTtsEvent("stop", utteranceId)
                        }
                    })
                    ttsReady = true
                    notifyWebViewTtsReady()
                    listOf(450L, 1500L, 3000L, 5000L).forEach { delay ->
                        mainHandler.postDelayed(::notifyWebViewTtsReady, delay)
                    }
                } else {
                    ttsReady = false
                }
            }
        } catch (_: Exception) {
            ttsReady = false
        }
    }

    private fun clearMatchingUtterance(utteranceId: String?) {
        if (utteranceId == null) return
        if (utteranceId == activeUtteranceId) activeUtteranceId = null
        if (utteranceId == activeTestUtteranceId) activeTestUtteranceId = null
    }

    private fun notifyWebViewTtsReady() {
        mainHandler.post {
            if (ttsReady) {
                webView?.evaluateJavascript(
                    "window.__onAndroidTtsReady && window.__onAndroidTtsReady();",
                    null
                )
            }
        }
    }

    private fun dispatchTtsEvent(eventType: String, utteranceId: String?) {
        val safeEvt = JSONObject.quote(eventType)
        val safeId = JSONObject.quote(utteranceId.orEmpty())
        mainHandler.post {
            webView?.evaluateJavascript(
                "window.__onAndroidTtsEvent && window.__onAndroidTtsEvent($safeEvt,$safeId);",
                null
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView?.saveState(outState)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_RECORD_AUDIO) {
            val req = pendingWebPermissionRequest
            pendingWebPermissionRequest = null
            if (req != null) {
                if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    req.grant(req.resources)
                } else {
                    req.deny()
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    private fun hideSystemUi() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                )
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            webView?.clearCache(false)
        }
    }

    override fun onPause() {
        super.onPause()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        webView?.onPause()
        webView?.pauseTimers()
    }

    override fun onResume() {
        super.onResume()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        webView?.resumeTimers()
        webView?.onResume()
        hideSystemUi()
        notifyWebViewTtsReady()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        activeUtteranceId = null
        activeTestUtteranceId = null
        ttsReady = false
        tts?.let {
            try {
                it.stop()
                it.shutdown()
            } catch (_: Exception) {
            }
        }
        tts = null
        pendingWebPermissionRequest?.deny()
        pendingWebPermissionRequest = null
        webView?.let {
            it.stopLoading()
            it.destroy()
        }
        webView = null
        super.onDestroy()
    }
}
