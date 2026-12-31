package com.cassiadev.sandboxhost.runtime.web

import com.cassiadev.sandboxhost.model.MiniAppManifest
import com.cassiadev.sandboxhost.model.RuntimeType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SandboxPolicyTest {

    private val qaLabManifest = MiniAppManifest(
        appId = "qa-lab",
        title = "QA Lab",
        runtimeType = RuntimeType.WEB_HTML,
        entryPoint = "miniapps/qa-lab/index.html",
    )

    @Test
    fun buildsPerAppVirtualOriginAndEntryUrl() {
        assertEquals("qa-lab.sandboxhost.local", SandboxPolicy.allowedHost("qa-lab"))
        assertEquals("https://qa-lab.sandboxhost.local", SandboxPolicy.allowedOrigin("qa-lab"))
        assertEquals(
            "https://qa-lab.sandboxhost.local/index.html",
            SandboxPolicy.entryUrl(qaLabManifest),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsafeAppIdContainingDots() {
        SandboxPolicy.allowedHost("qa.lab")
    }

    @Test
    fun resolvesSafeRelativePathsInsideMiniAppRoot() {
        assertEquals(
            "miniapps/qa-lab/index.html",
            SandboxPolicy.resolveAssetPath(qaLabManifest, ""),
        )
        assertEquals(
            "miniapps/qa-lab/index.html",
            SandboxPolicy.resolveAssetPath(qaLabManifest, "/"),
        )
        assertEquals(
            "miniapps/qa-lab/index.html",
            SandboxPolicy.resolveAssetPath(qaLabManifest, "/index.html?v=1#section"),
        )
        assertEquals(
            "miniapps/qa-lab/assets/app.js",
            SandboxPolicy.resolveAssetPath(qaLabManifest, "assets/app.js"),
        )
        assertEquals(
            "miniapps/qa-lab/assets/app+v2.js",
            SandboxPolicy.resolveAssetPath(qaLabManifest, "assets/app+v2.js"),
        )
        assertEquals(
            "miniapps/qa-lab/assets/my file.png",
            SandboxPolicy.resolveAssetPath(qaLabManifest, "assets/my%20file.png"),
        )
        assertEquals(
            "miniapps/qa-lab/assets/한글.js",
            SandboxPolicy.resolveAssetPath(qaLabManifest, "assets/%ED%95%9C%EA%B8%80.js"),
        )
    }

    @Test
    fun blocksAllPathTraversalAttempts() {
        val attacks = listOf(
            "../qa-lab-b/index.html",
            "/../qa-lab-b/index.html",
            "sub/../../qa-lab-b/index.html",
            "%2e%2e/qa-lab-b/index.html",
            "%252e%252e/qa-lab-b/index.html",
            "%25252e%25252e/qa-lab-b/index.html",
            "%25252525252e%25252525252e/qa-lab-b/index.html",
            "/index.html%3F/../qa-lab-b/index.html",
            "/index.html%23/../qa-lab-b/index.html",
            "/%23/../qa-lab-b/index.html",
            "/index.html%3Ffoo=bar",
            "assets/%2f..%2fqa-lab-b/index.html",
            "assets/%5c..%5cqa-lab-b/index.html",
            "assets/bad%ZZ.js",
            "..\\qa-lab-b\\index.html",
            "index.html\u0000.png",
            "index.html%00.png",
            "./index.html",
            "a//b.html",
        )
        attacks.forEach { attack ->
            assertNull("Expected traversal attack to be blocked: $attack", SandboxPolicy.resolveAssetPath(qaLabManifest, attack))
        }
    }

    @Test
    fun allowsOnlyExactVirtualHttpsOriginForRequests() {
        assertTrue(SandboxPolicy.isAllowedRequestUrl("qa-lab", "https://qa-lab.sandboxhost.local/index.html"))
        assertTrue(SandboxPolicy.isAllowedRequestUrl("qa-lab", "https://qa-lab.sandboxhost.local:443/app.js"))

        // Cross-app origin isolation
        assertFalse(SandboxPolicy.isAllowedRequestUrl("qa-lab", "https://qa-lab-b.sandboxhost.local/index.html"))

        // External domains, HTTP downgrade, spoofing, and dangerous schemes
        val blockedUrls = listOf(
            "http://qa-lab.sandboxhost.local/index.html",
            "https://qa-lab.sandboxhost.local:8443/index.html",
            "https://qa-lab.sandboxhost.local@evil.example/index.html",
            "https://evil.example/exfil",
            "file:///android_asset/miniapps/qa-lab/index.html",
            "content://com.cassiadev.sandboxhost/secret",
            "intent://scan/#Intent;scheme=zxing;end",
            "tel:01012345678",
        )
        blockedUrls.forEach { url ->
            assertFalse("Expected URL to be blocked: $url", SandboxPolicy.isAllowedRequestUrl("qa-lab", url))
        }
    }

    @Test
    fun blocksExternalNavigationDangerousSchemesAndSameOriginTraversal() {
        assertTrue(SandboxPolicy.shouldAllowNavigation(qaLabManifest, "https://qa-lab.sandboxhost.local/index.html"))
        assertTrue(SandboxPolicy.shouldAllowNavigation(qaLabManifest, "https://qa-lab.sandboxhost.local/"))

        assertFalse(SandboxPolicy.shouldAllowNavigation(qaLabManifest, "https://example.com"))
        assertFalse(SandboxPolicy.shouldAllowNavigation(qaLabManifest, "intent://open#Intent;end"))
        assertFalse(SandboxPolicy.shouldAllowNavigation(qaLabManifest, "tel:119"))
        assertFalse(SandboxPolicy.shouldAllowNavigation(qaLabManifest, "file:///etc/hosts"))
        assertFalse(SandboxPolicy.shouldAllowNavigation(qaLabManifest, "javascript:alert(1)"))
        assertFalse(
            SandboxPolicy.shouldAllowNavigation(
                qaLabManifest,
                "https://qa-lab.sandboxhost.local/%2e%2e/qa-lab-b/index.html",
            ),
        )
    }

    @Test
    fun providesExactSpecCspHeader() {
        val headers = SandboxPolicy.securityResponseHeaders()
        assertEquals(
            "default-src 'self' 'unsafe-inline' data: blob:; connect-src 'none';",
            headers["Content-Security-Policy"],
        )
        assertEquals("nosniff", headers["X-Content-Type-Options"])
    }

    @Test
    fun detectsChromiumCspAndLocalResourceConsoleMessages() {
        assertTrue(
            SandboxPolicy.isCspViolationConsoleMessage(
                "Refused to connect to 'https://evil.example/exfil' because it violates the following Content Security Policy directive: \"connect-src 'none'\".",
            ),
        )
        assertFalse(SandboxPolicy.isCspViolationConsoleMessage("Normal mini-app debug log"))
        assertFalse(SandboxPolicy.isCspViolationConsoleMessage(null))

        assertTrue(
            SandboxPolicy.isLocalResourceViolationConsoleMessage(
                "Not allowed to load local resource: file:///etc/hosts",
            ),
        )
        assertFalse(SandboxPolicy.isLocalResourceViolationConsoleMessage("Loaded ok"))
    }

    @Test
    fun resolvesNavigationAssetPathOnlyForAllowedSafeUrls() {
        assertEquals(
            "miniapps/qa-lab/index.html",
            SandboxPolicy.resolveNavigationAssetPath(qaLabManifest, "https://qa-lab.sandboxhost.local/index.html"),
        )
        assertNull(
            SandboxPolicy.resolveNavigationAssetPath(qaLabManifest, "https://qa-lab.sandboxhost.local/%252e%252e/qa-lab-b/index.html"),
        )
        assertNull(
            SandboxPolicy.resolveNavigationAssetPath(qaLabManifest, "https://example.com/index.html"),
        )
    }
}
