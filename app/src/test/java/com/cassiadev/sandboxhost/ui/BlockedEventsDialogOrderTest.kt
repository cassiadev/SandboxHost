package com.cassiadev.sandboxhost.ui

import com.cassiadev.sandboxhost.contract.BlockedSecurityEvent
import com.cassiadev.sandboxhost.contract.SecurityBlockCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BlockedEventsDialogOrderTest {

    private fun event(id: Long): BlockedSecurityEvent = BlockedSecurityEvent(
        id = id,
        appId = "qa-lab",
        target = "https://example.com/$id",
        category = SecurityBlockCategory.EXTERNAL_REQUEST,
        detail = "Blocked",
        timestampMillis = id * 1_000L,
    )

    @Test
    fun returnsNullWhenFewerThanTwoEventsExist() {
        assertNull(nextBlockedEventIdToFocus(emptyList()))
        assertNull(nextBlockedEventIdToFocus(listOf(event(1))))
    }

    @Test
    fun cyclesAcrossAllEventsWithoutPingPonging() {
        var stack = listOf(event(3), event(2), event(1))

        val visitedFrontIds = mutableListOf(stack.first().id)
        repeat(4) {
            val nextId = nextBlockedEventIdToFocus(stack)!!
            val target = stack.first { it.id == nextId }
            stack = listOf(target) + stack.filterNot { it.id == nextId }
            visitedFrontIds += stack.first().id
        }

        assertEquals(listOf(3L, 2L, 1L, 3L, 2L), visitedFrontIds)
    }
}
