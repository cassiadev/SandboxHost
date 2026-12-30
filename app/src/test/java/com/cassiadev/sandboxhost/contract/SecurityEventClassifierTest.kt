package com.cassiadev.sandboxhost.contract

import com.cassiadev.sandboxhost.model.SecurityBlockCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityEventClassifierTest {

    @Test
    fun classifiesAllSecurityCategoriesByPrefixAndScheme() {
        assertEquals(
            SecurityBlockCategory.CSP_POLICY,
            SecurityEventClassifier.classify("csp:Refused to connect to 'https://example.com'"),
        )
        assertEquals(
            SecurityBlockCategory.CSP_POLICY,
            SecurityEventClassifier.classify("CSP:Uppercase prefix still matches"),
        )
        assertEquals(
            SecurityBlockCategory.PATH_TRAVERSAL,
            SecurityEventClassifier.classify("path-traversal:../qa-lab-b/index.html"),
        )
        assertEquals(
            SecurityBlockCategory.LOCAL_RESOURCE,
            SecurityEventClassifier.classify("local-resource:Not allowed to load local resource: file:///etc/hosts"),
        )
        assertEquals(
            SecurityBlockCategory.BRIDGE_SECURITY,
            SecurityEventClassifier.classify("bridge:origin-mismatch:https://evil.example"),
        )
        assertEquals(
            SecurityBlockCategory.SCHEME_OR_NAVIGATION,
            SecurityEventClassifier.classify("nav:https://example.com"),
        )
        assertEquals(
            SecurityBlockCategory.SCHEME_OR_NAVIGATION,
            SecurityEventClassifier.classify("intent://settings#Intent;end"),
        )
        assertEquals(
            SecurityBlockCategory.SCHEME_OR_NAVIGATION,
            SecurityEventClassifier.classify("tel:01012345678"),
        )
        assertEquals(
            SecurityBlockCategory.SCHEME_OR_NAVIGATION,
            SecurityEventClassifier.classify("file:///etc/hosts"),
        )
        assertEquals(
            SecurityBlockCategory.SCHEME_OR_NAVIGATION,
            SecurityEventClassifier.classify("javascript:alert(1)"),
        )
        assertEquals(
            SecurityBlockCategory.EXTERNAL_REQUEST,
            SecurityEventClassifier.classify("https://evil.example/exfil"),
        )
    }

    @Test
    fun cleanTargetStripsInternalCategoryPrefixesAndTrimsWhitespace() {
        assertEquals(
            "https://example.com/exfil",
            SecurityEventClassifier.cleanTarget("nav: https://example.com/exfil "),
        )
        assertEquals(
            "Refused to connect",
            SecurityEventClassifier.cleanTarget("csp:Refused to connect"),
        )
        assertEquals(
            "Refused to connect",
            SecurityEventClassifier.cleanTarget("CSP: Refused to connect "),
        )
        assertEquals(
            "https://example.com/exfil",
            SecurityEventClassifier.cleanTarget("Nav:https://example.com/exfil"),
        )
        assertEquals(
            "../qa-lab-b/index.html",
            SecurityEventClassifier.cleanTarget("path-traversal:../qa-lab-b/index.html"),
        )
        assertEquals(
            "file:///etc/hosts",
            SecurityEventClassifier.cleanTarget("local-resource:file:///etc/hosts"),
        )
        assertEquals(
            "non-main-frame:https://evil.example",
            SecurityEventClassifier.cleanTarget("bridge:non-main-frame:https://evil.example"),
        )
        assertEquals(
            "https://evil.example/pixel.png",
            SecurityEventClassifier.cleanTarget("https://evil.example/pixel.png"),
        )
    }

    @Test
    fun providesNonBlankDescriptionForEveryCategory() {
        SecurityBlockCategory.entries.forEach { category ->
            val description = SecurityEventClassifier.describe(category)
            assertTrue("Expected non-blank description for $category", description.isNotBlank())
            assertTrue("Expected non-blank displayLabel for $category", category.displayLabel.isNotBlank())
        }
    }
}
