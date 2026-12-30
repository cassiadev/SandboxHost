package com.cassiadev.sandboxhost.registry

import com.cassiadev.sandboxhost.model.RuntimeType
import com.cassiadev.sandboxhost.runtime.web.SandboxPolicy
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniAppRegistryAssetsTest {

    @Test
    fun builtInWebManifestsResolveToExistingHtmlAssets() {
        val registry = BuiltInMiniAppRegistry()
        val webApps = registry.getAll().filter { it.runtimeType == RuntimeType.WEB_HTML }
        assertEquals(2, webApps.size)

        webApps.forEach { manifest ->
            val resolvedAssetPath = SandboxPolicy.resolveAssetPath(manifest, "/index.html")
            assertNotNull("Expected valid asset path for ${manifest.appId}", resolvedAssetPath)
            assertEquals(manifest.entryPoint, resolvedAssetPath)

            val assetFile = File("src/main/assets/$resolvedAssetPath")
            assertTrue(
                "Missing mini-app asset file at ${assetFile.path}",
                assetFile.isFile && assetFile.length() > 0L,
            )
        }
    }
}
