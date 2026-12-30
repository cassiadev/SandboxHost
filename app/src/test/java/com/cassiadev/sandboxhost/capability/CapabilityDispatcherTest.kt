package com.cassiadev.sandboxhost.capability

import java.io.IOException
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityDispatcherTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val validPngBase64: String = Base64.getEncoder().encodeToString(
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01, 0x02),
    )

    private fun createDispatcher(
        pendingImageStore: PendingImageStore = FakePendingImageStore(),
    ): CapabilityDispatcher {
        return CapabilityDispatcher(
            isolatedStorage = IsolatedStorage(InMemoryKeyValueStore()),
            mediaStoreSaver = MediaStoreSaver(
                pendingImageStore = pendingImageStore,
                clockMillis = { 999L },
            ),
        )
    }

    @Test
    fun storageSetAndGetEnforceAppIsolationAndReturnJson() {
        val dispatcher = createDispatcher()

        val setResult = dispatcher.dispatch(
            appId = "qa-lab",
            requestId = "req-1",
            action = CapabilityAction.STORAGE_SET,
            payload = """{"key":"secret","value":"hello-a"}""",
        )
        val setJson = json.parseToJsonElement(setResult.replyJson).jsonObject
        assertEquals("req-1", setJson["requestId"]?.jsonPrimitive?.content)
        assertTrue(setJson["ok"]!!.jsonPrimitive.boolean)
        assertTrue(setJson["data"]!!.jsonObject["saved"]!!.jsonPrimitive.boolean)

        val getSameApp = dispatcher.dispatch(
            appId = "qa-lab",
            requestId = "req-2",
            action = CapabilityAction.STORAGE_GET,
            payload = """{"key":"secret"}""",
        )
        val getSameJson = json.parseToJsonElement(getSameApp.replyJson).jsonObject
        assertTrue(getSameJson["ok"]!!.jsonPrimitive.boolean)
        assertTrue(getSameJson["data"]!!.jsonObject["found"]!!.jsonPrimitive.boolean)
        assertEquals("hello-a", getSameJson["data"]!!.jsonObject["value"]!!.jsonPrimitive.content)

        val getOtherApp = dispatcher.dispatch(
            appId = "qa-lab-b",
            requestId = "req-3",
            action = CapabilityAction.STORAGE_GET,
            payload = """{"key":"secret"}""",
        )
        val getOtherJson = json.parseToJsonElement(getOtherApp.replyJson).jsonObject
        assertTrue(getOtherJson["ok"]!!.jsonPrimitive.boolean)
        assertFalse(getOtherJson["data"]!!.jsonObject["found"]!!.jsonPrimitive.boolean)
        assertEquals(JsonNull, getOtherJson["data"]!!.jsonObject["value"])
    }

    @Test
    fun saveImageReturnsSavedUriAndMetadata() {
        val store = FakePendingImageStore()
        val dispatcher = createDispatcher(store)

        val result = dispatcher.dispatch(
            appId = "qa-lab",
            requestId = "req-img",
            action = CapabilityAction.SAVE_IMAGE,
            payload = """{"base64":"data:image/png;base64,$validPngBase64","fileName":"shot.png"}""",
        )

        val reply = json.parseToJsonElement(result.replyJson).jsonObject
        assertEquals("req-img", reply["requestId"]?.jsonPrimitive?.content)
        assertTrue(reply["ok"]!!.jsonPrimitive.boolean)
        assertEquals(
            "content://media/external/images/media/1",
            reply["data"]!!.jsonObject["uri"]!!.jsonPrimitive.content,
        )
        assertEquals("shot.png", reply["data"]!!.jsonObject["displayName"]!!.jsonPrimitive.content)
        assertEquals(10, reply["data"]!!.jsonObject["byteSize"]!!.jsonPrimitive.int)
        assertNull(result.toastMessage)
    }

    @Test
    fun saveImageReturnsErrorReplyWhenStorageWriteFails() {
        val store = FakePendingImageStore(failOnWrite = true)
        val dispatcher = createDispatcher(store)

        val result = dispatcher.dispatch(
            appId = "qa-lab",
            requestId = "req-img-fail",
            action = CapabilityAction.SAVE_IMAGE,
            payload = """{"base64":"$validPngBase64"}""",
        )

        val reply = json.parseToJsonElement(result.replyJson).jsonObject
        assertFalse(reply["ok"]!!.jsonPrimitive.boolean)
        assertEquals(
            "IMAGE_SAVE_FAILED",
            reply["error"]!!.jsonObject["code"]!!.jsonPrimitive.content,
        )
        assertTrue(store.entries.single().deleted)
    }

    @Test
    fun showToastReturnsToastMessageAndSuccessReply() {
        val dispatcher = createDispatcher()

        val result = dispatcher.dispatch(
            appId = "qa-lab",
            requestId = "req-toast",
            action = CapabilityAction.SHOW_TOAST,
            payload = """{"message":"Saved cleanly"}""",
        )

        assertEquals("Saved cleanly", result.toastMessage)
        val reply = json.parseToJsonElement(result.replyJson).jsonObject
        assertTrue(reply["ok"]!!.jsonPrimitive.boolean)
        assertTrue(reply["data"]!!.jsonObject["shown"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun returnsStructuredErrorsForUnknownActionAndMalformedPayload() {
        val dispatcher = createDispatcher()

        val unknown = dispatcher.dispatch(
            appId = "qa-lab",
            requestId = "req-unknown",
            action = "EXEC_SHELL",
            payload = """{}""",
        )
        val unknownJson = json.parseToJsonElement(unknown.replyJson).jsonObject
        assertFalse(unknownJson["ok"]!!.jsonPrimitive.boolean)
        assertEquals("UNKNOWN_ACTION", unknownJson["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)

        val invalid = dispatcher.dispatch(
            appId = "qa-lab",
            requestId = "req-bad-json",
            action = CapabilityAction.STORAGE_GET,
            payload = "{not-valid-json",
        )
        val invalidJson = json.parseToJsonElement(invalid.replyJson).jsonObject
        assertFalse(invalidJson["ok"]!!.jsonPrimitive.boolean)
        assertEquals("INVALID_PAYLOAD", invalidJson["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
    }

    @Test
    fun storageSetReturnsStorageErrorWhenUnderlyingStoreFailsOrExceedsBounds() {
        val failingStore = object : KeyValueStore {
            override fun putString(key: String, value: String) {
                throw IOException("Simulated disk commit failure")
            }

            override fun getString(key: String): String? = null
            override fun remove(key: String) = Unit
        }
        val failingDispatcher = CapabilityDispatcher(
            isolatedStorage = IsolatedStorage(failingStore),
            mediaStoreSaver = MediaStoreSaver(FakePendingImageStore()),
        )

        val ioFailure = failingDispatcher.dispatch(
            appId = "qa-lab",
            requestId = "req-io-fail",
            action = CapabilityAction.STORAGE_SET,
            payload = """{"key":"secret","value":"v"}""",
        )
        val ioFailureJson = json.parseToJsonElement(ioFailure.replyJson).jsonObject
        assertFalse(ioFailureJson["ok"]!!.jsonPrimitive.boolean)
        assertEquals("STORAGE_ERROR", ioFailureJson["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)

        val normalDispatcher = createDispatcher()
        val hugeValue = "x".repeat(IsolatedStorage.MAX_VALUE_LENGTH + 1)
        val oversized = normalDispatcher.dispatch(
            appId = "qa-lab",
            requestId = "req-oversized",
            action = CapabilityAction.STORAGE_SET,
            payload = """{"key":"secret","value":"$hugeValue"}""",
        )
        val oversizedJson = json.parseToJsonElement(oversized.replyJson).jsonObject
        assertFalse(oversizedJson["ok"]!!.jsonPrimitive.boolean)
        assertEquals("STORAGE_ERROR", oversizedJson["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
    }
}
