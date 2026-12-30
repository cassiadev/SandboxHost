package com.cassiadev.sandboxhost.registry

import com.cassiadev.sandboxhost.model.MiniAppManifest
import com.cassiadev.sandboxhost.model.RuntimeType

interface MiniAppRegistry {
    fun getAll(): List<MiniAppManifest>
    fun findById(appId: String): MiniAppManifest?
}

class BuiltInMiniAppRegistry(
    private val manifests: List<MiniAppManifest> = DefaultManifests,
) : MiniAppRegistry {

    private val manifestsById: Map<String, MiniAppManifest> = manifests.associateBy { it.appId }

    override fun getAll(): List<MiniAppManifest> = manifests

    override fun findById(appId: String): MiniAppManifest? = manifestsById[appId]

    companion object {
        val DefaultManifests: List<MiniAppManifest> = listOf(
            MiniAppManifest(
                appId = "qa-lab",
                title = "QA Lab",
                runtimeType = RuntimeType.WEB_HTML,
                entryPoint = "miniapps/qa-lab/index.html",
            ),
            MiniAppManifest(
                appId = "qa-lab-b",
                title = "QA Lab B",
                runtimeType = RuntimeType.WEB_HTML,
                entryPoint = "miniapps/qa-lab-b/index.html",
            ),
            MiniAppManifest(
                appId = "rn-demo-placeholder",
                title = "RN Demo (Phase 2)",
                runtimeType = RuntimeType.REACT_NATIVE,
                entryPoint = "bundles/demo.hbc",
            ),
        )
    }
}
