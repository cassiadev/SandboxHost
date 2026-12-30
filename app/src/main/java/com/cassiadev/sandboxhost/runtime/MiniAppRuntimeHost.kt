package com.cassiadev.sandboxhost.runtime

import com.cassiadev.sandboxhost.model.MiniAppManifest

/**
 * Runtime-agnostic host handle implemented by Phase 1 (WebView) and future Phase 2 (RN)
 * runtime cartridges so the host UI/effects layer can route capability replies and teardown
 * without depending on runtime-specific classes.
 */
interface MiniAppRuntimeHost {
    val manifest: MiniAppManifest

    fun deliverCapabilityReply(requestId: String, jsonResult: String)

    fun dispose()
}
