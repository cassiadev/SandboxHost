package com.cassiadev.sandboxhost.runtime

import com.cassiadev.sandboxhost.model.MiniAppManifest

/**
 * Runtime-agnostic host handle implemented by Phase 1 (WebView) and future Phase 2 (RN)
 * runtime cartridges so the host UI/effects layer can route capability replies, back
 * navigation, and teardown without depending on runtime-specific classes.
 */
interface MiniAppRuntimeHost {
    val manifest: MiniAppManifest

    fun deliverCapabilityReply(requestId: String, jsonResult: String)

    /**
     * Attempts to consume a back gesture inside the running mini-app (e.g. WebView history).
     * Returns `true` if handled internally, or `false` if the host should exit to the launcher.
     */
    fun navigateBack(): Boolean

    fun dispose()
}
