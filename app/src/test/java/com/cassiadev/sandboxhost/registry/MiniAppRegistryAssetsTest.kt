package com.cassiadev.sandboxhost.registry

import com.cassiadev.sandboxhost.model.RuntimeType
import com.cassiadev.sandboxhost.runtime.web.SandboxPolicy
import com.cassiadev.sandboxhost.runtime.web.WebThemeSync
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

    @Test
    fun builtInWebAssetsDeclareColorSchemeAndConsumeHostThemeTokens() {
        val registry = BuiltInMiniAppRegistry()
        val webApps = registry.getAll().filter { it.runtimeType == RuntimeType.WEB_HTML }

        webApps.forEach { manifest ->
            val html = File("src/main/assets/${manifest.entryPoint}").readText()
            assertTrue(
                "${manifest.appId} must declare light/dark color-scheme metadata",
                html.contains("""<meta name="color-scheme" content="light dark" />"""),
            )
            assertTrue(
                "${manifest.appId} must consume host background CSS variable ${WebThemeSync.CSS_VAR_BG}",
                html.contains("var(${WebThemeSync.CSS_VAR_BG}"),
            )
            assertTrue(
                "${manifest.appId} must consume host surface CSS variable ${WebThemeSync.CSS_VAR_SURFACE}",
                html.contains("var(${WebThemeSync.CSS_VAR_SURFACE}"),
            )
            assertTrue(
                "${manifest.appId} must support ${WebThemeSync.HOST_THEME_ATTRIBUTE} dark override",
                html.contains("""[${WebThemeSync.HOST_THEME_ATTRIBUTE}="dark"]"""),
            )
            assertTrue(
                "${manifest.appId} must include prefers-color-scheme dark media fallback",
                html.contains("@media (prefers-color-scheme: dark)"),
            )
        }
    }
}
