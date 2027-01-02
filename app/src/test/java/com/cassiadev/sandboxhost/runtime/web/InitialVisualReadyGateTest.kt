package com.cassiadev.sandboxhost.runtime.web

import org.junit.Assert.assertEquals
import org.junit.Test

class InitialVisualReadyGateTest {

    private data class ScheduledTimeout(
        val delayMillis: Long,
        val callback: () -> Unit,
    )

    @Test
    fun twoStageFlowSchedulesHardTimeoutThenShortensOnPageFinishedAndDeliversOnce() {
        val scheduled = mutableListOf<ScheduledTimeout>()
        var cancelCount = 0
        var readyCount = 0
        var visualCommitRequests = 0

        val gate = InitialVisualReadyGate(
            scheduleTimeout = { delay, cb -> scheduled += ScheduledTimeout(delay, cb) },
            cancelTimeout = { cancelCount += 1 },
            onReady = { readyCount += 1 },
        )

        gate.startInitialLoadWatchdog()
        assertEquals(1, scheduled.size)
        assertEquals(InitialVisualReadyGate.INITIAL_LOAD_HARD_TIMEOUT_MS, scheduled[0].delayMillis)

        gate.onAllowedPageFinished { visualCommitRequests += 1 }
        assertEquals(2, scheduled.size)
        assertEquals(InitialVisualReadyGate.VISUAL_COMMIT_TIMEOUT_MS, scheduled[1].delayMillis)
        assertEquals(1, visualCommitRequests)
        assertEquals(0, readyCount)

        gate.onVisualCommitReady()
        assertEquals(1, readyCount)
        assertEquals(1, cancelCount)

        // Firing previously scheduled callbacks afterward must be no-op.
        scheduled.forEach { it.callback() }
        assertEquals(1, readyCount)
    }

    @Test
    fun duplicatePageFinishedAndVisualCommitEventsOnlyDeliverOnce() {
        val scheduled = mutableListOf<ScheduledTimeout>()
        var readyCount = 0
        var visualCommitRequests = 0

        val gate = InitialVisualReadyGate(
            scheduleTimeout = { delay, cb -> scheduled += ScheduledTimeout(delay, cb) },
            cancelTimeout = {},
            onReady = { readyCount += 1 },
        )

        gate.onAllowedPageFinished { visualCommitRequests += 1 }
        gate.onAllowedPageFinished { visualCommitRequests += 1 }
        assertEquals(1, visualCommitRequests)
        assertEquals(1, scheduled.size)

        gate.onVisualCommitReady()
        gate.onVisualCommitReady()
        assertEquals(1, readyCount)
    }

    @Test
    fun hardTimeoutDeliversReadyWhenPageNeverFinishesAndIgnoresLateEvents() {
        val scheduled = mutableListOf<ScheduledTimeout>()
        var cancelCount = 0
        var readyCount = 0
        var visualCommitRequests = 0

        val gate = InitialVisualReadyGate(
            scheduleTimeout = { delay, cb -> scheduled += ScheduledTimeout(delay, cb) },
            cancelTimeout = { cancelCount += 1 },
            onReady = { readyCount += 1 },
        )

        gate.startInitialLoadWatchdog()
        scheduled.single().callback()

        assertEquals(1, readyCount)
        assertEquals(1, cancelCount)

        gate.onAllowedPageFinished { visualCommitRequests += 1 }
        gate.onVisualCommitReady()
        assertEquals(0, visualCommitRequests)
        assertEquals(1, readyCount)
    }

    @Test
    fun visualCommitTimeoutDeliversReadyAndIgnoresStaleInitialTimeout() {
        val scheduled = mutableListOf<ScheduledTimeout>()
        var readyCount = 0

        val gate = InitialVisualReadyGate(
            scheduleTimeout = { delay, cb -> scheduled += ScheduledTimeout(delay, cb) },
            cancelTimeout = {},
            onReady = { readyCount += 1 },
        )

        gate.startInitialLoadWatchdog()
        gate.onAllowedPageFinished {}
        assertEquals(2, scheduled.size)

        // Even if the stale stage-1 timeout races and fires, it must be ignored.
        scheduled[0].callback()
        assertEquals(0, readyCount)

        // Stage-2 visual commit timeout fires and recovers the cover.
        scheduled[1].callback()
        assertEquals(1, readyCount)

        // Late visual commit must not double-deliver.
        gate.onVisualCommitReady()
        assertEquals(1, readyCount)
    }

    @Test
    fun disposeSuppressesPendingTimeoutsAndFutureCallbacks() {
        val scheduled = mutableListOf<ScheduledTimeout>()
        var cancelCount = 0
        var readyCount = 0
        var visualCommitRequests = 0

        val gate = InitialVisualReadyGate(
            scheduleTimeout = { delay, cb -> scheduled += ScheduledTimeout(delay, cb) },
            cancelTimeout = { cancelCount += 1 },
            onReady = { readyCount += 1 },
        )

        gate.startInitialLoadWatchdog()
        gate.dispose()
        assertEquals(1, cancelCount)

        scheduled.forEach { it.callback() }
        gate.onAllowedPageFinished { visualCommitRequests += 1 }
        gate.onVisualCommitReady()
        gate.startInitialLoadWatchdog()

        assertEquals(0, visualCommitRequests)
        assertEquals(0, readyCount)
        assertEquals(1, scheduled.size)
    }

    @Test
    fun synchronousVisualCommitInsideRequestCallbackDeliversOnceAndCancelsWatchdog() {
        var cancelCount = 0
        var readyCount = 0

        lateinit var gate: InitialVisualReadyGate
        gate = InitialVisualReadyGate(
            scheduleTimeout = { _, _ -> },
            cancelTimeout = { cancelCount += 1 },
            onReady = { readyCount += 1 },
        )

        gate.onAllowedPageFinished {
            gate.onVisualCommitReady()
        }

        assertEquals(1, readyCount)
        assertEquals(1, cancelCount)
    }

    @Test
    fun startWatchdogAfterPageFinishedDoesNotOverwriteVisualCommitTimeout() {
        val scheduled = mutableListOf<ScheduledTimeout>()
        val gate = InitialVisualReadyGate(
            scheduleTimeout = { delay, cb -> scheduled += ScheduledTimeout(delay, cb) },
            cancelTimeout = {},
            onReady = {},
        )

        gate.onAllowedPageFinished {}
        gate.startInitialLoadWatchdog()

        assertEquals(1, scheduled.size)
        assertEquals(InitialVisualReadyGate.VISUAL_COMMIT_TIMEOUT_MS, scheduled.single().delayMillis)
    }
}
