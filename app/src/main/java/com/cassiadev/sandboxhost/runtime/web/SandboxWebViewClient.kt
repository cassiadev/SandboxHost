package com.cassiadev.sandboxhost.runtime.web

import android.content.res.AssetManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import com.cassiadev.sandboxhost.model.MiniAppManifest
import com.cassiadev.sandboxhost.model.RuntimeTerminationReason
import com.cassiadev.sandboxhost.model.SecurityBlockCategory
import java.io.ByteArrayInputStream
import java.io.IOException

/**
 * WebViewClient enforcing the Phase 1 sandbox boundary:
 * 1. Serves mini-app assets exclusively via [WebViewAssetLoader] on https://{appId}.sandboxhost.local/
 * 2. Blocks every external request and path traversal attempt with HTTP 403 + security event
 * 3. Blocks external navigation, dangerous schemes (`intent://`, `tel:`, `file://`), and missing/escaped
 *    same-origin navigation targets so the user is never stranded on ERR_HTTP_RESPONSE_CODE_FAILURE
 * 4. Applies strict CSP headers on every intercepted response
 * 5. Handles renderer process termination gracefully so the host process survives
 */
class SandboxWebViewClient(
    private val manifest: MiniAppManifest,
    private val assetManager: AssetManager,
    private val onRuntimeReady: (appId: String) -> Unit,
    private val onSecurityEventBlocked: (target: String, category: SecurityBlockCategory) -> Unit,
    private val onRuntimeTerminated: (reason: RuntimeTerminationReason) -> Unit,
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
    private val onAllowedPageLoaded: ((WebView) -> Unit)? = null,
) : WebViewClient() {

    private val callbackToken = Any()
    private val readyTimeoutToken = Any()

    @Volatile
    private var disposed: Boolean = false

    private val readyGate = InitialVisualReadyGate(
        scheduleTimeout = { delayMillis, onTimeout ->
            if (!disposed) {
                mainHandler.removeCallbacksAndMessages(readyTimeoutToken)
                mainHandler.postAtTime(
                    {
                        if (!disposed) {
                            onTimeout()
                        }
                    },
                    readyTimeoutToken,
                    SystemClock.uptimeMillis() + delayMillis,
                )
            }
        },
        cancelTimeout = {
            mainHandler.removeCallbacksAndMessages(readyTimeoutToken)
        },
        onReady = {
            postToMain { onRuntimeReady(manifest.appId) }
        },
    )

    private val assetLoader: WebViewAssetLoader = WebViewAssetLoader.Builder()
        .setDomain(SandboxPolicy.allowedHost(manifest.appId))
        .setHttpAllowed(false)
        .addPathHandler(
            "/",
            MiniAppAssetPathHandler(
                manifest = manifest,
                assetManager = assetManager,
                onTraversalBlocked = { path ->
                    postToMain { onSecurityEventBlocked(path, SecurityBlockCategory.PATH_TRAVERSAL) }
                },
            ),
        )
        .build()

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest,
    ): WebResourceResponse {
        val urlString = request.url.toString()
        if (!SandboxPolicy.isAllowedRequestUrl(manifest.appId, urlString)) {
            postToMain { onSecurityEventBlocked(urlString, SecurityBlockCategory.EXTERNAL_REQUEST) }
            return forbiddenResponse()
        }

        // Normalize explicit default HTTPS port :443 so WebViewAssetLoader authority matching aligns with SandboxPolicy.
        val lookupUri = if (request.url.port == 443) {
            request.url.buildUpon()
                .encodedAuthority(SandboxPolicy.allowedHost(manifest.appId))
                .build()
        } else {
            request.url
        }

        // Never return null: falling back to the real network would leak DNS or allow bypass.
        val response = assetLoader.shouldInterceptRequest(lookupUri)
        if (response == null) {
            postToMain { onSecurityEventBlocked(urlString, SecurityBlockCategory.EXTERNAL_REQUEST) }
            return forbiddenResponse()
        }
        return response
    }

    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
    ): Boolean {
        val urlString = request.url.toString()
        if (!SandboxPolicy.isAllowedRequestUrl(manifest.appId, urlString)) {
            postToMain { onSecurityEventBlocked(urlString, SecurityBlockCategory.SCHEME_OR_NAVIGATION) }
            return true
        }

        val resolvedAssetPath = SandboxPolicy.resolveNavigationAssetPath(manifest, urlString)
        if (resolvedAssetPath == null) {
            postToMain { onSecurityEventBlocked(urlString, SecurityBlockCategory.PATH_TRAVERSAL) }
            return true
        }

        if (!assetExists(resolvedAssetPath)) {
            // Prevents Chromium's GURL-collapsed traversal (e.g. /%2e%2e/other-app/index.html ->
            // /other-app/index.html) from stranding the user on ERR_HTTP_RESPONSE_CODE_FAILURE.
            postToMain {
                onSecurityEventBlocked(
                    "$urlString (not found in ${manifest.appId} assets)",
                    SecurityBlockCategory.PATH_TRAVERSAL,
                )
            }
            return true
        }

        return false
    }

    override fun onPageFinished(view: WebView, url: String?) {
        super.onPageFinished(view, url)
        if (disposed) return
        if (url != null && SandboxPolicy.isAllowedRequestUrl(manifest.appId, url)) {
            onAllowedPageLoaded?.invoke(view)
            readyGate.onAllowedPageFinished {
                requestVisualStateCommit(view)
            }
        }
    }

    fun startInitialLoadWatchdog() {
        if (disposed) return
        readyGate.startInitialLoadWatchdog()
    }

    override fun onRenderProcessGone(
        view: WebView,
        detail: RenderProcessGoneDetail,
    ): Boolean {
        readyGate.dispose()
        val didCrash = detail.didCrash()
        val priority = detail.rendererPriorityAtExit()
        val detailMessage = if (didCrash) {
            "WebView renderer crashed (priority=$priority)"
        } else {
            "WebView renderer killed by OS (priority=$priority)"
        }
        val reason = RuntimeTerminationReason(
            didCrash = didCrash,
            detail = detailMessage,
        )
        postToMain { onRuntimeTerminated(reason) }
        // Return true so the host application process survives renderer death.
        return true
    }

    fun dispose() {
        disposed = true
        readyGate.dispose()
        mainHandler.removeCallbacksAndMessages(callbackToken)
        mainHandler.removeCallbacksAndMessages(readyTimeoutToken)
    }

    private fun requestVisualStateCommit(view: WebView) {
        if (disposed) return
        try {
            view.postVisualStateCallback(
                INITIAL_VISUAL_STATE_REQUEST_ID,
                object : WebView.VisualStateCallback() {
                    override fun onComplete(completedRequestId: Long) {
                        if (completedRequestId == INITIAL_VISUAL_STATE_REQUEST_ID) {
                            postToMain { notifyVisualReadyAfterFrame(view) }
                        }
                    }
                },
            )
        } catch (_: Throwable) {
            notifyVisualReadyAfterFrame(view)
        }
    }

    private fun notifyVisualReadyAfterFrame(view: WebView) {
        if (disposed) return
        if (view.isAttachedToWindow) {
            view.postOnAnimation {
                if (!disposed) {
                    readyGate.onVisualCommitReady()
                }
            }
        } else {
            postToMain {
                readyGate.onVisualCommitReady()
            }
        }
    }

    private fun assetExists(assetPath: String): Boolean {
        return try {
            assetManager.open(assetPath).use { true }
        } catch (_: IOException) {
            false
        }
    }

    private fun postToMain(block: () -> Unit) {
        if (disposed) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (!disposed) {
                block()
            }
        } else {
            mainHandler.postAtTime(
                {
                    if (!disposed) {
                        block()
                    }
                },
                callbackToken,
                SystemClock.uptimeMillis(),
            )
        }
    }

    private class MiniAppAssetPathHandler(
        private val manifest: MiniAppManifest,
        private val assetManager: AssetManager,
        private val onTraversalBlocked: (String) -> Unit,
    ) : WebViewAssetLoader.PathHandler {

        override fun handle(path: String): WebResourceResponse {
            val resolvedAssetPath = SandboxPolicy.resolveAssetPath(manifest, path)
            if (resolvedAssetPath == null) {
                onTraversalBlocked(path)
                return forbiddenResponse()
            }

            return try {
                val inputStream = assetManager.open(resolvedAssetPath)
                val mimeType = SandboxPolicy.mimeTypeForPath(resolvedAssetPath)
                val encoding = SandboxPolicy.encodingForMimeType(mimeType)
                WebResourceResponse(
                    mimeType,
                    encoding,
                    200,
                    "OK",
                    SandboxPolicy.securityResponseHeaders(),
                    inputStream,
                )
            } catch (_: IOException) {
                notFoundResponse()
            }
        }
    }

    companion object {
        private const val INITIAL_VISUAL_STATE_REQUEST_ID = 1L

        fun forbiddenResponse(): WebResourceResponse = WebResourceResponse(
            "text/plain",
            "UTF-8",
            403,
            "Forbidden",
            SandboxPolicy.securityResponseHeaders(),
            ByteArrayInputStream(ByteArray(0)),
        )

        fun notFoundResponse(): WebResourceResponse = WebResourceResponse(
            "text/plain",
            "UTF-8",
            404,
            "Not Found",
            SandboxPolicy.securityResponseHeaders(),
            ByteArrayInputStream(ByteArray(0)),
        )
    }
}

/**
 * Observes Chromium Blink security console errors so Layer 1 blocks (CSP violations on
 * `fetch`, `navigator.sendBeacon`, external `<img>`, and local `file://` resource blocks)
 * are surfaced to the host security counter and Blocked Events Inspector.
 */
class SandboxWebChromeClient(
    private val onSecurityEventBlocked: (target: String, category: SecurityBlockCategory) -> Unit,
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
) : WebChromeClient() {

    private val callbackToken = Any()

    @Volatile
    private var disposed: Boolean = false

    fun dispose() {
        disposed = true
        mainHandler.removeCallbacksAndMessages(callbackToken)
    }

    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
        if (disposed || consoleMessage == null) return false
        val message = consoleMessage.message().orEmpty()
        val category = when {
            consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR &&
                SandboxPolicy.isCspViolationConsoleMessage(message) -> SecurityBlockCategory.CSP_POLICY

            SandboxPolicy.isLocalResourceViolationConsoleMessage(message) -> SecurityBlockCategory.LOCAL_RESOURCE

            else -> null
        }

        if (category != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                if (!disposed) {
                    onSecurityEventBlocked(message, category)
                }
            } else {
                mainHandler.postAtTime(
                    {
                        if (!disposed) {
                            onSecurityEventBlocked(message, category)
                        }
                    },
                    callbackToken,
                    SystemClock.uptimeMillis(),
                )
            }
        }
        return false
    }
}
