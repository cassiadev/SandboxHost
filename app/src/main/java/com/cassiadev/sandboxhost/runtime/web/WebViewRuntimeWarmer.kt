package com.cassiadev.sandboxhost.runtime.web

import android.content.Context
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import java.util.concurrent.Executors

/**
 * Pure Kotlin once-per-process coordinator for asynchronous WebView startup.
 * Guarantees idempotent launch and completion tracking on both success and failure.
 */
internal class WebViewWarmupCoordinator(
    private val launchStartUp: (onComplete: () -> Unit) -> Unit,
) {
    private val lock = Any()
    private var started: Boolean = false

    @Volatile
    var isReady: Boolean = false
        private set

    fun ensureStarted() {
        val shouldLaunch = synchronized(lock) {
            if (started) {
                false
            } else {
                started = true
                true
            }
        }
        if (!shouldLaunch) return

        try {
            launchStartUp {
                isReady = true
            }
        } catch (_: Throwable) {
            isReady = true
        }
    }
}

/**
 * Process-wide asynchronous Chromium WebView pre-warmer backed by [WebViewCompat.startUpWebView].
 * Shifts heavy APK / `libwebviewchromium.so` initialization off the Main Thread right after the
 * launcher's first frame so first-time mini-app launch starts significantly faster.
 */
object WebViewRuntimeWarmer {

    private val lock = Any()
    private var appContext: Context? = null

    private val coordinator = WebViewWarmupCoordinator { onComplete ->
        val context = synchronized(lock) { appContext }
        if (context == null) {
            onComplete()
            return@WebViewWarmupCoordinator
        }

        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "sandboxhost-webview-warmup").apply {
                isDaemon = true
            }
        }
        val config = WebViewStartUpConfig.Builder(executor)
            .setShouldRunUiThreadStartUpTasks(true)
            .build()

        try {
            WebViewCompat.startUpWebView(
                context,
                config,
                object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                    override fun onResult(result: WebViewStartUpResult) {
                        executor.shutdown()
                        onComplete()
                    }

                    override fun onError(error: WebViewStartupException) {
                        executor.shutdown()
                        onComplete()
                    }
                },
            )
        } catch (_: Throwable) {
            executor.shutdown()
            onComplete()
        }
    }

    fun warmUp(context: Context) {
        synchronized(lock) {
            if (appContext == null) {
                appContext = context.applicationContext
            }
        }
        coordinator.ensureStarted()
    }
}
