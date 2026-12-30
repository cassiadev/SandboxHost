package com.cassiadev.sandboxhost.runtime.web

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WebMessageBridgeParserTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun parsesObjectPayloadMessage() {
        val parsed = WebBridgeMessageParser.parse(
            """{"requestId":"req-1","action":"STORAGE_SET","payload":{"key":"k","value":"v"}}""",
        )

        assertNotNull(parsed)
        assertEquals("req-1", parsed!!.requestId)
        assertEquals("STORAGE_SET", parsed.action)
        val payloadObj = json.parseToJsonElement(parsed.payloadJson).jsonObject
        assertEquals("k", payloadObj["key"]?.jsonPrimitive?.content)
        assertEquals("v", payloadObj["value"]?.jsonPrimitive?.content)
    }

    @Test
    fun parsesStringPayloadAndMissingPayloadMessages() {
        val withStringPayload = WebBridgeMessageParser.parse(
            """{"requestId":"req-2","action":"SHOW_TOAST","payload":"{\"message\":\"hi\"}"}""",
        )
        assertNotNull(withStringPayload)
        assertEquals("""{"message":"hi"}""", withStringPayload!!.payloadJson)

        val withoutPayload = WebBridgeMessageParser.parse(
            """{"requestId":"req-3","action":"PING"}""",
        )
        assertNotNull(withoutPayload)
        assertEquals("{}", withoutPayload!!.payloadJson)
    }

    @Test
    fun rejectsMalformedOrIncompleteMessages() {
        assertNull(WebBridgeMessageParser.parse(null))
        assertNull(WebBridgeMessageParser.parse(""))
        assertNull(WebBridgeMessageParser.parse("not-json"))
        assertNull(WebBridgeMessageParser.parse("""{"action":"SHOW_TOAST","payload":{}}"""))
        assertNull(WebBridgeMessageParser.parse("""{"requestId":"   ","action":"SHOW_TOAST"}"""))
        assertNull(WebBridgeMessageParser.parse("""{"requestId":"req-1","action":""}"""))
        assertNull(WebBridgeMessageParser.parse("""{"requestId":"req-1","action":"TEST","payload":[1,2,3]}"""))
    }

    @Test
    fun buildsStructuredInvalidMessageErrorJson() {
        val raw = WebBridgeMessageParser.invalidMessageErrorJson("Bad format")
        val obj = json.parseToJsonElement(raw).jsonObject
        assertFalse(obj["ok"]!!.jsonPrimitive.boolean)
        assertEquals("INVALID_BRIDGE_MESSAGE", obj["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
        assertEquals("Bad format", obj["error"]!!.jsonObject["message"]!!.jsonPrimitive.content)
    }
}
