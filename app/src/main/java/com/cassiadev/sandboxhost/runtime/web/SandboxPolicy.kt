package com.cassiadev.sandboxhost.runtime.web

import com.cassiadev.sandboxhost.model.MiniAppManifest
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Pure Kotlin security policy for Phase 1 WebView mini-app sandboxing:
 * - Per-app virtual HTTPS origin: https://{appId}.sandboxhost.local
 * - Strict Path Traversal protection for asset serving
 * - Strict external URL & dangerous scheme blocking (file://, intent://, tel:, etc.)
 * - Content-Security-Policy header enforcement
 */
object SandboxPolicy {
    const val VIRTUAL_DOMAIN_SUFFIX = "sandboxhost.local"
    const val CSP_HEADER_NAME = "Content-Security-Policy"
    const val CSP_HEADER_VALUE =
        "default-src 'self' 'unsafe-inline' data: blob:; connect-src 'none';"

    private val DNS_SAFE_APP_ID_REGEX = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$")

    fun allowedHost(appId: String): String {
        val normalized = appId.trim().lowercase()
        require(DNS_SAFE_APP_ID_REGEX.matches(normalized)) {
            "Mini-app appId must be a valid DNS label (lowercase letters, digits, hyphens): $appId"
        }
        return "$normalized.$VIRTUAL_DOMAIN_SUFFIX"
    }

    fun allowedOrigin(appId: String): String = "https://${allowedHost(appId)}"

    fun entryUrl(manifest: MiniAppManifest): String {
        val fileName = entryFileName(manifest.entryPoint)
        return "${allowedOrigin(manifest.appId)}/$fileName"
    }

    fun assetRootDirectory(entryPoint: String): String {
        val normalized = normalizeEntryPoint(entryPoint)
        return normalized.substringBeforeLast('/', missingDelimiterValue = "")
    }

    fun entryFileName(entryPoint: String): String {
        val normalized = normalizeEntryPoint(entryPoint)
        return normalized.substringAfterLast('/')
    }

    /**
     * Resolves a virtual URL path to an asset path strictly confined within the mini-app's
     * entry directory. Returns null on any path traversal attempt (`..`, backslashes, null bytes,
     * encoded traversal, or empty segments).
     */
    fun resolveAssetPath(manifest: MiniAppManifest, requestedPath: String): String? {
        if (containsDangerousRawChars(requestedPath)) return null

        val decodedPath = decodePathSafely(requestedPath) ?: return null
        if (containsDangerousRawChars(decodedPath)) return null

        val trimmedPath = decodedPath.substringBefore('?').substringBefore('#')
        val relative = trimmedPath.trimStart('/')
        val effectiveRelative = if (relative.isEmpty()) {
            entryFileName(manifest.entryPoint)
        } else {
            relative
        }

        val segments = effectiveRelative.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) {
            return null
        }

        val rootDir = assetRootDirectory(manifest.entryPoint)
        val joined = if (rootDir.isEmpty()) {
            segments.joinToString("/")
        } else {
            "$rootDir/${segments.joinToString("/")}"
        }

        if (rootDir.isNotEmpty() && !joined.startsWith("$rootDir/")) {
            return null
        }
        return joined
    }

    fun isAllowedRequestUrl(appId: String, urlString: String): Boolean {
        val uri = parseUri(urlString) ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.rawUserInfo != null) return false
        if (uri.port != -1 && uri.port != 443) return false

        val expectedHost = runCatching { allowedHost(appId) }.getOrNull() ?: return false
        return uri.host.equals(expectedHost, ignoreCase = true)
    }

    /**
     * Determines whether top-level navigation to [urlString] is permitted.
     * Blocks all external origins and non-HTTPS schemes (`intent://`, `tel:`, `file://`, etc.)
     * as well as same-origin path traversal URLs.
     */
    fun shouldAllowNavigation(manifest: MiniAppManifest, urlString: String): Boolean {
        return resolveNavigationAssetPath(manifest, urlString) != null
    }

    /**
     * Resolves a top-level navigation [urlString] to a confined asset path if and only if
     * it stays on the mini-app's virtual HTTPS origin and passes path traversal validation.
     */
    fun resolveNavigationAssetPath(manifest: MiniAppManifest, urlString: String): String? {
        if (!isAllowedRequestUrl(manifest.appId, urlString)) return null
        val uri = parseUri(urlString) ?: return null
        val rawPath = uri.rawPath.orEmpty()
        return resolveAssetPath(manifest, rawPath)
    }

    fun securityResponseHeaders(): Map<String, String> = mapOf(
        CSP_HEADER_NAME to CSP_HEADER_VALUE,
        "X-Content-Type-Options" to "nosniff",
        "Cache-Control" to "no-store",
    )

    fun mimeTypeForPath(path: String): String {
        val extension = path.substringAfterLast('.', missingDelimiterValue = "").lowercase()
        return when (extension) {
            "html", "htm" -> "text/html"
            "js", "mjs" -> "application/javascript"
            "css" -> "text/css"
            "json" -> "application/json"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "ico" -> "image/x-icon"
            "wasm" -> "application/wasm"
            "txt" -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    fun encodingForMimeType(mimeType: String): String? {
        return if (
            mimeType.startsWith("text/") ||
            mimeType == "application/javascript" ||
            mimeType == "application/json" ||
            mimeType == "image/svg+xml"
        ) {
            "UTF-8"
        } else {
            null
        }
    }

    fun isCspViolationConsoleMessage(message: String?): Boolean {
        if (message.isNullOrBlank()) return false
        return message.contains("Content Security Policy", ignoreCase = true) &&
            message.contains("Refused to", ignoreCase = true)
    }

    fun isLocalResourceViolationConsoleMessage(message: String?): Boolean {
        if (message.isNullOrBlank()) return false
        return message.contains("Not allowed to load local resource", ignoreCase = true)
    }

    private fun normalizeEntryPoint(entryPoint: String): String {
        val trimmed = entryPoint.trim().trimStart('/')
        require(trimmed.isNotEmpty() && !containsDangerousRawChars(trimmed)) {
            "Invalid manifest entryPoint: $entryPoint"
        }
        val segments = trimmed.split('/')
        require(segments.none { it.isEmpty() || it == "." || it == ".." }) {
            "Manifest entryPoint must not contain traversal or empty segments: $entryPoint"
        }
        return segments.joinToString("/")
    }

    private fun containsDangerousRawChars(value: String): Boolean {
        return value.contains('\\') || value.contains('\u0000')
    }

    private fun decodePathSafely(path: String): String? {
        return try {
            // Decode twice to catch double-encoded traversal (%252e%252e)
            val once = URLDecoder.decode(path, StandardCharsets.UTF_8.name())
            URLDecoder.decode(once, StandardCharsets.UTF_8.name())
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun parseUri(urlString: String): URI? {
        if (urlString.isBlank()) return null
        return try {
            URI(urlString)
        } catch (_: Exception) {
            null
        }
    }
}
