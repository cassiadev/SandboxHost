package com.cassiadev.sandboxhost.runtime.web

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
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
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.cassiadev.sandboxhost.model.MiniAppManifest
import com.cassiadev.sandboxhost.model.RuntimeTerminationReason
import com.cassiadev.sandboxhost.model.SecurityBlockCategory
import com.cassiadev.sandboxhost.runtime.MiniAppRuntimeHost

/**
 * Owns a single sandboxed [WebView] instance and its [WebMessageBridge].
 * On disposal or remount, detaches the listener, clears pending replies, removes the
 * WebView from its parent [ViewGroup], and calls [WebView.destroy].
 */
class WebRuntimeController(
    override val manifest: MiniAppManifest,
) : MiniAppRuntimeHost {

    private var containerView: FrameLayout? = null
    private var webView: WebView? = null
    private var bridge: WebMessageBridge? = null
    private var webViewClient: SandboxWebViewClient? = null
    private var webChromeClient: SandboxWebChromeClient? = null
    private var themeScriptHandler: ScriptHandler? = null
    private var documentStartScriptRegistered: Boolean = false
    private var appliedThemePalette: HostWebThemePalette? = null
    @Volatile
    private var disposed: Boolean = false
    @Volatile
    private var rendererDead: Boolean = false

    @SuppressLint("SetJavaScriptEnabled")
    fun createAndLoadContainer(
        context: Context,
        themePalette: HostWebThemePalette,
        onRuntimeReady: (appId: String) -> Unit,
        onSecurityEventBlocked: (target: String, category: SecurityBlockCategory) -> Unit,
        onCapabilityRequested: (requestId: String, action: String, payload: String) -> Unit,
        onRuntimeTerminated: (reason: RuntimeTerminationReason) -> Unit,
    ): FrameLayout {
        dispose()
        disposed = false
        rendererDead = false

        val hostContainer = FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            clipChildren = true
            clipToPadding = true
            setBackgroundColor(themePalette.opaqueBackgroundArgb)
        }

        val createdWebView = WebView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(themePalette.opaqueBackgroundArgb)
            configureHardenedSettings(this)
        }
        hostContainer.addView(createdWebView)

        val guardedRuntimeReady: (String) -> Unit = { appId ->
            if (!disposed && !rendererDead) {
                onRuntimeReady(appId)
            }
        }
        val guardedSecurityBlocked: (String, SecurityBlockCategory) -> Unit = { target, category ->
            if (!disposed && !rendererDead) {
                onSecurityEventBlocked(target, category)
            }
        }
        val guardedCapabilityRequested: (String, String, String) -> Unit = { requestId, action, payload ->
            if (!disposed && !rendererDead) {
                onCapabilityRequested(requestId, action, payload)
            }
        }

        val messageBridge = WebMessageBridge(
            appId = manifest.appId,
            onCapabilityRequested = guardedCapabilityRequested,
            onSecurityEventBlocked = guardedSecurityBlocked,
        )
        val bridgeAttached = messageBridge.attach(createdWebView)
        if (!bridgeAttached) {
            guardedSecurityBlocked("web-message-listener-unsupported", SecurityBlockCategory.BRIDGE_SECURITY)
        }

        val client = SandboxWebViewClient(
            manifest = manifest,
            assetManager = context.assets,
            onRuntimeReady = guardedRuntimeReady,
            onSecurityEventBlocked = guardedSecurityBlocked,
            onRuntimeTerminated = { reason ->
                if (!disposed && !rendererDead) {
                    rendererDead = true
                    messageBridge.clearPendingReplies()
                    onRuntimeTerminated(reason)
                }
            },
            onAllowedPageLoaded = { loadedView ->
                applyFallbackThemeScriptIfNeeded(loadedView)
            },
        )
        val chromeClient = SandboxWebChromeClient(
            onSecurityEventBlocked = guardedSecurityBlocked,
        )

        createdWebView.webViewClient = client
        createdWebView.webChromeClient = chromeClient

        containerView = hostContainer
        webView = createdWebView
        bridge = messageBridge
        webViewClient = client
        webChromeClient = chromeClient

        applyThemeToWebView(
            target = createdWebView,
            palette = themePalette,
            evaluateImmediately = false,
        )

        client.startInitialLoadWatchdog()
        createdWebView.loadUrl(SandboxPolicy.entryUrl(manifest))
        return hostContainer
    }

    fun updateTheme(themePalette: HostWebThemePalette) {
        if (disposed || rendererDead) return
        if (appliedThemePalette == themePalette) return
        val activeWebView = webView ?: return
        applyThemeToWebView(
            target = activeWebView,
            palette = themePalette,
            evaluateImmediately = true,
        )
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
        if (
            disposed &&
            containerView == null &&
            webView == null &&
            bridge == null &&
            webViewClient == null &&
            webChromeClient == null &&
            themeScriptHandler == null
        ) {
            return
        }
        disposed = true

        val activeBridge = bridge
        val activeWebView = webView
        val activeClient = webViewClient
        val activeChromeClient = webChromeClient
        val activeThemeScriptHandler = themeScriptHandler
        containerView = null
        bridge = null
        webView = null
        webViewClient = null
        webChromeClient = null
        themeScriptHandler = null
        documentStartScriptRegistered = false
        appliedThemePalette = null

        activeClient?.dispose()
        activeChromeClient?.dispose()
        activeBridge?.detach(activeWebView)
        try {
            activeThemeScriptHandler?.remove()
        } catch (_: Throwable) {
            // Best-effort script cleanup.
        }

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
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(target.settings, false)
        }
        // Disable all cookies (not only 3rd-party) because `sandboxhost.local` is not on the PSL;
        // otherwise one mini-app could set `Domain=sandboxhost.local` cookies readable by sibling mini-apps.
        CookieManager.getInstance().apply {
            setAcceptCookie(false)
            setAcceptThirdPartyCookies(target, false)
            removeAllCookies(null)
        }
    }

    private fun applyThemeToWebView(
        target: WebView,
        palette: HostWebThemePalette,
        evaluateImmediately: Boolean,
    ) {
        appliedThemePalette = palette
        containerView?.setBackgroundColor(palette.opaqueBackgroundArgb)
        target.setBackgroundColor(palette.opaqueBackgroundArgb)

        val script = WebThemeSync.buildDocumentStartScript(palette)
        var registered = false
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                themeScriptHandler?.remove()
            } catch (_: Throwable) {
                // Best-effort removal of previous document-start theme script.
            }
            themeScriptHandler = null
            try {
                themeScriptHandler = WebViewCompat.addDocumentStartJavaScript(
                    target,
                    script,
                    setOf(SandboxPolicy.allowedOrigin(manifest.appId)),
                )
                registered = true
            } catch (_: Throwable) {
                themeScriptHandler = null
            }
        }
        documentStartScriptRegistered = registered

        if (evaluateImmediately) {
            evaluateThemeScriptSafely(target, script)
        }
    }

    private fun applyFallbackThemeScriptIfNeeded(target: WebView) {
        if (disposed || rendererDead || documentStartScriptRegistered) return
        val palette = appliedThemePalette ?: return
        evaluateThemeScriptSafely(target, WebThemeSync.buildDocumentStartScript(palette))
    }

    private fun evaluateThemeScriptSafely(target: WebView, script: String) {
        try {
            target.evaluateJavascript(script, null)
        } catch (_: Throwable) {
            // Best-effort theme sync when host palette changes or DOCUMENT_START_SCRIPT is unavailable.
        }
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
    themePalette: HostWebThemePalette,
    onRuntimeHostAttached: (MiniAppRuntimeHost) -> Unit,
    onRuntimeHostDetached: (MiniAppRuntimeHost) -> Unit,
    onRuntimeReady: (appId: String) -> Unit,
    onSecurityEventBlocked: (target: String, category: SecurityBlockCategory) -> Unit,
    onCapabilityRequested: (requestId: String, action: String, payload: String) -> Unit,
    onRuntimeTerminated: (reason: RuntimeTerminationReason) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestThemePalette by rememberUpdatedState(themePalette)
    val latestOnRuntimeHostAttached by rememberUpdatedState(onRuntimeHostAttached)
    val latestOnRuntimeHostDetached by rememberUpdatedState(onRuntimeHostDetached)
    val latestOnRuntimeReady by rememberUpdatedState(onRuntimeReady)
    val latestOnSecurityEventBlocked by rememberUpdatedState(onSecurityEventBlocked)
    val latestOnCapabilityRequested by rememberUpdatedState(onCapabilityRequested)
    val latestOnRuntimeTerminated by rememberUpdatedState(onRuntimeTerminated)
    val lifecycleOwner = LocalLifecycleOwner.current

    key(manifest.appId, remountGeneration) {
        val controller = remember(manifest, remountGeneration) {
            WebRuntimeController(manifest)
        }

        DisposableEffect(controller) {
            latestOnRuntimeHostAttached(controller)
            onDispose {
                controller.dispose()
                latestOnRuntimeHostDetached(controller)
            }
        }

        DisposableEffect(controller, lifecycleOwner) {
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
            }
        }

        AndroidView(
            modifier = modifier,
            factory = { context ->
                controller.createAndLoadContainer(
                    context = context,
                    themePalette = latestThemePalette,
                    onRuntimeReady = { appId -> latestOnRuntimeReady(appId) },
                    onSecurityEventBlocked = { target, category ->
                        latestOnSecurityEventBlocked(target, category)
                    },
                    onCapabilityRequested = { requestId, action, payload ->
                        latestOnCapabilityRequested(requestId, action, payload)
                    },
                    onRuntimeTerminated = { reason -> latestOnRuntimeTerminated(reason) },
                )
            },
            update = {
                controller.updateTheme(themePalette)
            },
            onRelease = {
                controller.dispose()
            },
        )
    }
}
