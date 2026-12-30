package com.cassiadev.sandboxhost.runtime.web

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cassiadev.sandboxhost.model.MiniAppManifest
import com.cassiadev.sandboxhost.model.RuntimeTerminationReason
import com.cassiadev.sandboxhost.runtime.MiniAppRuntimeHost

/**
 * Owns a single sandboxed [WebView] instance and its [WebMessageBridge].
 * On disposal or remount, detaches the listener, clears pending replies, removes the
 * WebView from its parent [ViewGroup], and calls [WebView.destroy].
 */
class WebRuntimeController(
    override val manifest: MiniAppManifest,
) : MiniAppRuntimeHost {

    private var webView: WebView? = null
    private var bridge: WebMessageBridge? = null
    private var disposed: Boolean = false
    private var rendererDead: Boolean = false

    @SuppressLint("SetJavaScriptEnabled")
    fun createAndLoadWebView(
        context: Context,
        onRuntimeReady: (appId: String) -> Unit,
        onSecurityEventBlocked: (target: String) -> Unit,
        onCapabilityRequested: (requestId: String, action: String, payload: String) -> Unit,
        onRuntimeTerminated: (reason: RuntimeTerminationReason) -> Unit,
    ): WebView {
        dispose()
        disposed = false
        rendererDead = false

        val createdWebView = WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            configureHardenedSettings(this)
        }

        val messageBridge = WebMessageBridge(
            appId = manifest.appId,
            onCapabilityRequested = onCapabilityRequested,
            onSecurityEventBlocked = onSecurityEventBlocked,
        )
        messageBridge.attach(createdWebView)

        createdWebView.webViewClient = SandboxWebViewClient(
            manifest = manifest,
            assetManager = context.assets,
            onRuntimeReady = onRuntimeReady,
            onSecurityEventBlocked = onSecurityEventBlocked,
            onRuntimeTerminated = { reason ->
                rendererDead = true
                messageBridge.clearPendingReplies()
                onRuntimeTerminated(reason)
            },
        )
        createdWebView.webChromeClient = SandboxWebChromeClient(
            onSecurityEventBlocked = onSecurityEventBlocked,
        )

        webView = createdWebView
        bridge = messageBridge

        createdWebView.loadUrl(SandboxPolicy.entryUrl(manifest))
        return createdWebView
    }

    fun onHostResume() {
        if (disposed || rendererDead) return
        webView?.onResume()
    }

    fun onHostPause() {
        if (disposed || rendererDead) return
        webView?.onPause()
    }

    override fun deliverCapabilityReply(requestId: String, jsonResult: String) {
        if (disposed || rendererDead) return
        bridge?.deliverReply(requestId, jsonResult)
    }

    override fun navigateBack(): Boolean {
        if (disposed || rendererDead) return false
        val target = webView ?: return false
        if (target.canGoBack()) {
            target.goBack()
            return true
        }
        return false
    }

    override fun dispose() {
        if (disposed && webView == null && bridge == null) return
        disposed = true

        val activeBridge = bridge
        val activeWebView = webView
        bridge = null
        webView = null

        activeBridge?.detach(activeWebView)

        if (activeWebView != null) {
            try {
                activeWebView.stopLoading()
                activeWebView.webChromeClient = null
                activeWebView.webViewClient = WebViewClient()
                (activeWebView.parent as? ViewGroup)?.removeView(activeWebView)
                activeWebView.removeAllViews()
                activeWebView.destroy()
            } catch (_: Throwable) {
                // Best-effort teardown even if renderer already died.
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    private fun configureHardenedSettings(target: WebView) {
        target.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            builtInZoomControls = false
            displayZoomControls = false
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(target, false)
    }
}

/**
 * Compose wrapper for a sandboxed HTML mini-app.
 * Changing [manifest].appId or incrementing [remountGeneration] disposes the previous
 * [WebView] (parent detach + pendingReplies clear + destroy) and mounts a clean new instance.
 */
@Composable
fun WebRuntimeContainer(
    manifest: MiniAppManifest,
    remountGeneration: Int,
    onRuntimeHostChanged: (MiniAppRuntimeHost?) -> Unit,
    onRuntimeReady: (appId: String) -> Unit,
    onSecurityEventBlocked: (target: String) -> Unit,
    onCapabilityRequested: (requestId: String, action: String, payload: String) -> Unit,
    onRuntimeTerminated: (reason: RuntimeTerminationReason) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestOnRuntimeHostChanged by rememberUpdatedState(onRuntimeHostChanged)
    val latestOnRuntimeReady by rememberUpdatedState(onRuntimeReady)
    val latestOnSecurityEventBlocked by rememberUpdatedState(onSecurityEventBlocked)
    val latestOnCapabilityRequested by rememberUpdatedState(onCapabilityRequested)
    val latestOnRuntimeTerminated by rememberUpdatedState(onRuntimeTerminated)
    val lifecycleOwner = LocalLifecycleOwner.current

    key(manifest.appId, remountGeneration) {
        val controller = remember(manifest, remountGeneration) {
            WebRuntimeController(manifest)
        }

        DisposableEffect(controller, lifecycleOwner) {
            latestOnRuntimeHostChanged(controller)
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> controller.onHostResume()
                    Lifecycle.Event.ON_PAUSE -> controller.onHostPause()
                    else -> Unit
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)

            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
                controller.dispose()
                latestOnRuntimeHostChanged(null)
            }
        }

        AndroidView(
            modifier = modifier,
            factory = { context ->
                controller.createAndLoadWebView(
                    context = context,
                    onRuntimeReady = { appId -> latestOnRuntimeReady(appId) },
                    onSecurityEventBlocked = { target -> latestOnSecurityEventBlocked(target) },
                    onCapabilityRequested = { requestId, action, payload ->
                        latestOnCapabilityRequested(requestId, action, payload)
                    },
                    onRuntimeTerminated = { reason -> latestOnRuntimeTerminated(reason) },
                )
            },
            onRelease = {
                controller.dispose()
            },
        )
    }
}
