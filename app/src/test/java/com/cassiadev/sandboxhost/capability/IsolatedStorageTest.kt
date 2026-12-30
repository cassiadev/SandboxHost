package com.cassiadev.sandboxhost.capability

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IsolatedStorageTest {

    @Test
    fun isolatesValuesAcrossDifferentMiniAppIds() {
        val storage = IsolatedStorage(InMemoryKeyValueStore())

        storage.set(appId = "qa-lab", key = "token", value = "secret-from-a")

        assertEquals("secret-from-a", storage.get(appId = "qa-lab", key = "token"))
        assertNull(storage.get(appId = "qa-lab-b", key = "token"))

        storage.set(appId = "qa-lab-b", key = "token", value = "secret-from-b")

        assertEquals("secret-from-a", storage.get(appId = "qa-lab", key = "token"))
        assertEquals("secret-from-b", storage.get(appId = "qa-lab-b", key = "token"))
    }

    @Test
    fun removesOnlyWithinTargetAppNamespace() {
        val storage = IsolatedStorage(InMemoryKeyValueStore())
        storage.set(appId = "qa-lab", key = "draft", value = "a")
        storage.set(appId = "qa-lab-b", key = "draft", value = "b")

        storage.remove(appId = "qa-lab", key = "draft")

        assertNull(storage.get(appId = "qa-lab", key = "draft"))
        assertEquals("b", storage.get(appId = "qa-lab-b", key = "draft"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsAppIdContainingNamespaceDelimiter() {
        val storage = IsolatedStorage(InMemoryKeyValueStore())
        storage.set(appId = "qa-lab:spoof", key = "token", value = "bad")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankKey() {
        val storage = IsolatedStorage(InMemoryKeyValueStore())
        storage.set(appId = "qa-lab", key = "   ", value = "value")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedKey() {
        val storage = IsolatedStorage(InMemoryKeyValueStore())
        storage.set(
            appId = "qa-lab",
            key = "k".repeat(IsolatedStorage.MAX_KEY_LENGTH + 1),
            value = "value",
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOversizedValue() {
        val storage = IsolatedStorage(InMemoryKeyValueStore())
        storage.set(
            appId = "qa-lab",
            key = "large_key",
            value = "v".repeat(IsolatedStorage.MAX_VALUE_LENGTH + 1),
        )
    }
}
