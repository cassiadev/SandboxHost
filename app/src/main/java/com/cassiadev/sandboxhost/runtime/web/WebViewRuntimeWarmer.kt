package com.cassiadev.sandboxhost.runtime.web

import android.content.Context
import android.util.Log
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Pure Kotlin once-per-process coordinator for asynchronous WebView startup.
 * Guarantees idempotent launch and completion tracking on both success and failure.
 */
internal class WebViewWarmupCoordinator {
    private val lock = Any()
    private var started: Boolean = false

    @Volatile
    var isReady: Boolean = false
        private set

    fun ensureStarted(launchStartUp: (onComplete: () -> Unit) -> Unit) {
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

    private const val TAG = "WebViewRuntimeWarmer"
    private const val WORKER_IDLE_TIMEOUT_SECONDS = 10L

    private val coordinator = WebViewWarmupCoordinator()

    val isReady: Boolean
        get() = coordinator.isReady

    fun warmUp(context: Context) {
        val appContext = context.applicationContext ?: context
        coordinator.ensureStarted { onComplete ->
            val threadFactory = ThreadFactory { runnable ->
                Thread(runnable, "sandboxhost-webview-warmup").apply {
                    isDaemon = true
                }
            }
            // allowCoreThreadTimeOut ensures the single worker reclaims itself even if an OEM
            // WebView never delivers onResult/onError.
            val executor = ThreadPoolExecutor(
                1,
                1,
                WORKER_IDLE_TIMEOUT_SECONDS,
                TimeUnit.SECONDS,
                LinkedBlockingQueue(),
                threadFactory,
            ).apply {
                allowCoreThreadTimeOut(true)
            }
            val config = WebViewStartUpConfig.Builder(executor)
                .setShouldRunUiThreadStartUpTasks(true)
                .build()

            try {
                WebViewCompat.startUpWebView(
                    appContext,
                    config,
                    object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                        override fun onResult(result: WebViewStartUpResult) {
                            executor.shutdown()
                            onComplete()
                        }

                        override fun onError(error: WebViewStartupException) {
                            Log.w(TAG, "Async WebView startup reported error; falling back to on-demand init", error)
                            executor.shutdown()
                            onComplete()
                        }
                    },
                )
            } catch (t: Throwable) {
                Log.w(TAG, "Async WebView startup threw; falling back to on-demand init", t)
                executor.shutdown()
                onComplete()
            }
        }
    }
}
