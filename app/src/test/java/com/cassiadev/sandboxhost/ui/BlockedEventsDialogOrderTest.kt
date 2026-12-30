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

    @Test
    fun continuesSequentialCycleAfterManualJumpToOldestEvent() {
        // User manually tapped #1 -> stack order is [1, 3, 2], stable order is [3, 2, 1]
        var stack = listOf(event(1), event(3), event(2))

        val visitedFrontIds = mutableListOf(stack.first().id)
        repeat(3) {
            val nextId = nextBlockedEventIdToFocus(stack)!!
            val target = stack.first { it.id == nextId }
            stack = listOf(target) + stack.filterNot { it.id == nextId }
            visitedFrontIds += stack.first().id
        }

        assertEquals(listOf(1L, 3L, 2L, 1L), visitedFrontIds)
    }

    @Test
    fun cyclesAcrossMoreThanFiveStackedEventsIncludingOffDeckItems() {
        var stack = (6L downTo 1L).map(::event)

        val visitedFrontIds = mutableListOf(stack.first().id)
        repeat(6) {
            val nextId = nextBlockedEventIdToFocus(stack)!!
            val target = stack.first { it.id == nextId }
            stack = listOf(target) + stack.filterNot { it.id == nextId }
            visitedFrontIds += stack.first().id
        }

        assertEquals(listOf(6L, 5L, 4L, 3L, 2L, 1L, 6L), visitedFrontIds)
    }

    @Test
    fun fallsBackToFirstOrderedEventWhenFrontIdIsAbsentFromOrderedList() {
        val nextId = nextBlockedEventIdToFocus(
            events = listOf(event(99)),
            orderedEvents = listOf(event(5), event(4)),
        )
        assertEquals(5L, nextId)
    }
}
