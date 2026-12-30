package com.cassiadev.sandboxhost.runtime.web

import android.content.res.AssetManager
import android.os.Handler
import android.os.Looper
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
import java.io.ByteArrayInputStream
import java.io.IOException

/**
 * WebViewClient enforcing the Phase 1 sandbox boundary:
 * 1. Serves mini-app assets exclusively via [WebViewAssetLoader] on https://{appId}.sandboxhost.local/
 * 2. Blocks every external request and path traversal attempt with HTTP 403 + security event
 * 3. Blocks external navigation and dangerous schemes (`intent://`, `tel:`, `file://`, etc.)
 * 4. Applies strict CSP headers on every intercepted response
 * 5. Handles renderer process termination gracefully so the host process survives
 */
class SandboxWebViewClient(
    private val manifest: MiniAppManifest,
    assetManager: AssetManager,
    private val onRuntimeReady: (appId: String) -> Unit,
    private val onSecurityEventBlocked: (target: String) -> Unit,
    private val onRuntimeTerminated: (reason: RuntimeTerminationReason) -> Unit,
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
) : WebViewClient() {

    private val assetLoader: WebViewAssetLoader = WebViewAssetLoader.Builder()
        .setDomain(SandboxPolicy.allowedHost(manifest.appId))
        .setHttpAllowed(false)
        .addPathHandler(
            "/",
            MiniAppAssetPathHandler(
                manifest = manifest,
                assetManager = assetManager,
                onTraversalBlocked = { path ->
                    postToMain { onSecurityEventBlocked("path-traversal:$path") }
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
            postToMain { onSecurityEventBlocked(urlString) }
            return forbiddenResponse()
        }

        // Never return null: falling back to the real network would leak DNS or allow bypass.
        val response = assetLoader.shouldInterceptRequest(request.url)
        if (response == null) {
            postToMain { onSecurityEventBlocked(urlString) }
            return forbiddenResponse()
        }
        return response
    }

    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
    ): Boolean {
        val urlString = request.url.toString()
        if (SandboxPolicy.shouldAllowNavigation(manifest, urlString)) {
            return false
        }
        postToMain { onSecurityEventBlocked(urlString) }
        return true
    }

    override fun onPageFinished(view: WebView, url: String?) {
        super.onPageFinished(view, url)
        if (url != null && SandboxPolicy.isAllowedRequestUrl(manifest.appId, url)) {
            postToMain { onRuntimeReady(manifest.appId) }
        }
    }

    override fun onRenderProcessGone(
        view: WebView,
        detail: RenderProcessGoneDetail,
    ): Boolean {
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

    private fun postToMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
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
 * Observes Chromium Blink CSP violation console errors so Layer 1 (CSP) blocks of
 * `fetch`, `navigator.sendBeacon`, and external `<img>` are also surfaced to the host
 * security counter even before requests reach [SandboxWebViewClient.shouldInterceptRequest].
 */
class SandboxWebChromeClient(
    private val onSecurityEventBlocked: (target: String) -> Unit,
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
) : WebChromeClient() {

    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
        if (
            consoleMessage != null &&
            consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR &&
            SandboxPolicy.isCspViolationConsoleMessage(consoleMessage.message())
        ) {
            val target = "csp:${consoleMessage.message()}"
            if (Looper.myLooper() == Looper.getMainLooper()) {
                onSecurityEventBlocked(target)
            } else {
                mainHandler.post { onSecurityEventBlocked(target) }
            }
        }
        return false
    }
}
