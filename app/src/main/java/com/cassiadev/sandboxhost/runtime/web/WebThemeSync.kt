package com.cassiadev.sandboxhost.runtime.web

import java.util.Locale

/**
 * Pure Kotlin snapshot of the host app's active Material theme tokens to synchronize
 * with a sandboxed HTML mini-app before first paint.
 *
 * All colors are serialized as opaque `#rrggbb` hex values, and [opaqueBackgroundArgb]
 * guarantees WebView never composites translucent layers over Vulkan HWUI.
 */
data class HostWebThemePalette(
    val isDark: Boolean,
    val backgroundArgb: Int,
    val surfaceArgb: Int,
    val wellSurfaceArgb: Int,
    val borderArgb: Int,
    val textArgb: Int,
    val textMutedArgb: Int,
    val primaryArgb: Int,
    val onPrimaryArgb: Int,
    val primaryContainerArgb: Int,
    val onPrimaryContainerArgb: Int,
) {
    val opaqueBackgroundArgb: Int
        get() = backgroundArgb or OPAQUE_ALPHA_MASK

    val themeModeToken: String
        get() = if (isDark) "dark" else "light"

    companion object {
        private const val OPAQUE_ALPHA_MASK = 0xFF000000.toInt()
    }
}

/**
 * Builds an origin-locked `document_start` script that applies the host's active theme tokens
 * (`data-host-theme`, `colorScheme`, root `backgroundColor`, and `--host-*` CSS custom properties)
 * to `document.documentElement` before the first paint.
 */
internal object WebThemeSync {

    const val HOST_THEME_ATTRIBUTE = "data-host-theme"
    const val CSS_VAR_BG = "--host-bg"
    const val CSS_VAR_SURFACE = "--host-surface"
    const val CSS_VAR_WELL = "--host-well"
    const val CSS_VAR_BORDER = "--host-border"
    const val CSS_VAR_TEXT = "--host-text"
    const val CSS_VAR_TEXT_MUTED = "--host-text-muted"
    const val CSS_VAR_PRIMARY = "--host-primary"
    const val CSS_VAR_ON_PRIMARY = "--host-on-primary"
    const val CSS_VAR_PRIMARY_CONTAINER = "--host-primary-container"
    const val CSS_VAR_ON_PRIMARY_CONTAINER = "--host-on-primary-container"

    fun argbToOpaqueCssHex(argb: Int): String {
        val rgb = argb and 0x00FFFFFF
        return String.format(Locale.US, "#%06x", rgb)
    }

    fun buildCssVariables(palette: HostWebThemePalette): Map<String, String> = linkedMapOf(
        CSS_VAR_BG to argbToOpaqueCssHex(palette.opaqueBackgroundArgb),
        CSS_VAR_SURFACE to argbToOpaqueCssHex(palette.surfaceArgb),
        CSS_VAR_WELL to argbToOpaqueCssHex(palette.wellSurfaceArgb),
        CSS_VAR_BORDER to argbToOpaqueCssHex(palette.borderArgb),
        CSS_VAR_TEXT to argbToOpaqueCssHex(palette.textArgb),
        CSS_VAR_TEXT_MUTED to argbToOpaqueCssHex(palette.textMutedArgb),
        CSS_VAR_PRIMARY to argbToOpaqueCssHex(palette.primaryArgb),
        CSS_VAR_ON_PRIMARY to argbToOpaqueCssHex(palette.onPrimaryArgb),
        CSS_VAR_PRIMARY_CONTAINER to argbToOpaqueCssHex(palette.primaryContainerArgb),
        CSS_VAR_ON_PRIMARY_CONTAINER to argbToOpaqueCssHex(palette.onPrimaryContainerArgb),
    )

    fun buildDocumentStartScript(palette: HostWebThemePalette): String {
        val themeToken = palette.themeModeToken
        val bgHex = argbToOpaqueCssHex(palette.opaqueBackgroundArgb)
        val varsEntries = buildCssVariables(palette).entries.joinToString(",") { (name, value) ->
            "[\"$name\",\"$value\"]"
        }

        // Only serialized from fixed enums/constants and bit-masked 24-bit hex colors.
        return """
            (function(){
              var t="$themeToken";
              var bg="$bgHex";
              var vars=[$varsEntries];
              function apply(r){
                if(!r)return false;
                r.setAttribute("$HOST_THEME_ATTRIBUTE",t);
                r.style.colorScheme=t;
                r.style.backgroundColor=bg;
                for(var i=0;i<vars.length;i++){
                  r.style.setProperty(vars[i][0],vars[i][1]);
                }
                return true;
              }
              if(!apply(document.documentElement)){
                try{
                  new MutationObserver(function(_,o){
                    if(apply(document.documentElement))o.disconnect();
                  }).observe(document,{childList:true});
                }catch(_){}
              }
            })();
        """.trimIndent()
    }
}
