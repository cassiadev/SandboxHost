package com.cassiadev.sandboxhost.runtime.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebThemeSyncTest {

    private val darkPalette = HostWebThemePalette(
        isDark = true,
        backgroundArgb = 0x800F172A.toInt(), // Semi-transparent input must be forced opaque
        surfaceArgb = 0xFF1E293B.toInt(),
        wellSurfaceArgb = 0xFF020617.toInt(),
        borderArgb = 0xFF334155.toInt(),
        textArgb = 0xFFF8FAFC.toInt(),
        textMutedArgb = 0xFF94A3B8.toInt(),
        primaryArgb = 0xFF818CF8.toInt(),
        onPrimaryArgb = 0xFF1E1B4B.toInt(),
        primaryContainerArgb = 0xFF312E81.toInt(),
        onPrimaryContainerArgb = 0xFFE0E7FF.toInt(),
    )

    private val lightPalette = HostWebThemePalette(
        isDark = false,
        backgroundArgb = 0xFFF8FAFC.toInt(),
        surfaceArgb = 0xFFFFFFFF.toInt(),
        wellSurfaceArgb = 0xFFF1F5F9.toInt(),
        borderArgb = 0xFFCBD5E1.toInt(),
        textArgb = 0xFF0F172A.toInt(),
        textMutedArgb = 0xFF475569.toInt(),
        primaryArgb = 0xFF4338CA.toInt(),
        onPrimaryArgb = 0xFFFFFFFF.toInt(),
        primaryContainerArgb = 0xFFE0E7FF.toInt(),
        onPrimaryContainerArgb = 0xFF1E1B4B.toInt(),
    )

    @Test
    fun forcesOpaqueBackgroundArgbEvenWhenAlphaIsTranslucent() {
        assertEquals(0xFF0F172A.toInt(), darkPalette.opaqueBackgroundArgb)
        assertEquals("#0f172a", WebThemeSync.argbToOpaqueCssHex(darkPalette.backgroundArgb))
        assertEquals("#000000", WebThemeSync.argbToOpaqueCssHex(0x00000000))
    }

    @Test
    fun buildsExpectedCssVariableMapForDarkAndLightPalettes() {
        val darkVars = WebThemeSync.buildCssVariables(darkPalette)
        assertEquals("#0f172a", darkVars[WebThemeSync.CSS_VAR_BG])
        assertEquals("#1e293b", darkVars[WebThemeSync.CSS_VAR_SURFACE])
        assertEquals("#020617", darkVars[WebThemeSync.CSS_VAR_WELL])
        assertEquals("#334155", darkVars[WebThemeSync.CSS_VAR_BORDER])
        assertEquals("#f8fafc", darkVars[WebThemeSync.CSS_VAR_TEXT])
        assertEquals("#94a3b8", darkVars[WebThemeSync.CSS_VAR_TEXT_MUTED])
        assertEquals("#818cf8", darkVars[WebThemeSync.CSS_VAR_PRIMARY])
        assertEquals("#1e1b4b", darkVars[WebThemeSync.CSS_VAR_ON_PRIMARY])
        assertEquals("#312e81", darkVars[WebThemeSync.CSS_VAR_PRIMARY_CONTAINER])
        assertEquals("#e0e7ff", darkVars[WebThemeSync.CSS_VAR_ON_PRIMARY_CONTAINER])

        val lightVars = WebThemeSync.buildCssVariables(lightPalette)
        assertEquals("#f8fafc", lightVars[WebThemeSync.CSS_VAR_BG])
        assertEquals("#ffffff", lightVars[WebThemeSync.CSS_VAR_SURFACE])
        assertEquals("#f1f5f9", lightVars[WebThemeSync.CSS_VAR_WELL])
        assertEquals("#4338ca", lightVars[WebThemeSync.CSS_VAR_PRIMARY])
    }

    @Test
    fun generatesSelfContainedDocumentStartScriptSettingThemeAndFallbackObserver() {
        val script = WebThemeSync.buildDocumentStartScript(darkPalette)

        assertTrue(script.contains("""var t="dark";"""))
        assertTrue(script.contains("""r.setAttribute("data-host-theme",t);"""))
        assertTrue(script.contains("""r.style.colorScheme=t;"""))
        assertTrue(script.contains("""["--host-bg","#0f172a"]"""))
        assertTrue(script.contains("""["--host-primary","#818cf8"]"""))
        assertTrue(script.contains("""document.getElementById("${WebThemeSync.BASE_THEME_STYLE_ID}")"""))
        assertTrue(script.contains("""html{background-color:var(--host-bg);}"""))
        assertFalse(script.contains("r.style.backgroundColor="))
        assertTrue(script.contains("MutationObserver"))
    }

    @Test
    fun generatesLightThemeTokenForLightPalette() {
        val script = WebThemeSync.buildDocumentStartScript(lightPalette)

        assertTrue(script.contains("""var t="light";"""))
        assertTrue(script.contains("""["--host-bg","#f8fafc"]"""))
    }
}
