package com.cassiadev.sandboxhost.runtime.web

/**
 * Pure Kotlin state gate coordinating the two-stage initial readiness signal for a WebView load:
 * 1. [startInitialLoadWatchdog] arms a generous hard timeout ([INITIAL_LOAD_HARD_TIMEOUT_MS])
 *    before `loadUrl()` so cold renderer startup is never cut short prematurely.
 * 2. [onAllowedPageFinished] transitions to the visual-commit stage (at most once), rescheduling
 *    a shorter timeout ([VISUAL_COMMIT_TIMEOUT_MS]) as a safety net in case `postVisualStateCallback`
 *    never fires.
 * 3. [onVisualCommitReady] (or timeout expiration) delivers [onReady] at most once and cancels any
 *    pending timeout.
 * 4. [dispose] permanently suppresses all future requests and readiness callbacks.
 */
internal class InitialVisualReadyGate(
    private val scheduleTimeout: (delayMillis: Long, onTimeout: () -> Unit) -> Unit,
    private val cancelTimeout: () -> Unit,
    private val onReady: () -> Unit,
    private val initialLoadHardTimeoutMs: Long = INITIAL_LOAD_HARD_TIMEOUT_MS,
    private val visualCommitTimeoutMs: Long = VISUAL_COMMIT_TIMEOUT_MS,
) {
    private val lock = Any()
    private var disposed: Boolean = false
    private var visualCommitRequested: Boolean = false
    private var readyDelivered: Boolean = false
    private var timeoutGeneration: Long = 0L

    fun startInitialLoadWatchdog() {
        val generation: Long
        synchronized(lock) {
            if (disposed || readyDelivered || visualCommitRequested) return
            timeoutGeneration += 1L
            generation = timeoutGeneration
        }
        scheduleTimeout(initialLoadHardTimeoutMs) {
            onTimeoutFired(generation)
        }
    }

    fun onAllowedPageFinished(requestVisualCommit: () -> Unit) {
        val generation: Long
        synchronized(lock) {
            if (disposed || readyDelivered || visualCommitRequested) return
            visualCommitRequested = true
            timeoutGeneration += 1L
            generation = timeoutGeneration
        }
        // Shorten watchdog once DOM load completes so a stalled VisualStateCallback recovers quickly.
        scheduleTimeout(visualCommitTimeoutMs) {
            onTimeoutFired(generation)
        }
        requestVisualCommit()
    }

    fun onVisualCommitReady() {
        deliverReadyOnce()
    }

    fun dispose() {
        synchronized(lock) {
            if (disposed) return
            disposed = true
            timeoutGeneration += 1L
        }
        cancelTimeout()
    }

    private fun onTimeoutFired(expectedGeneration: Long) {
        val shouldDeliver = synchronized(lock) {
            if (disposed || readyDelivered || timeoutGeneration != expectedGeneration) {
                false
            } else {
                readyDelivered = true
                true
            }
        }
        if (shouldDeliver) {
            cancelTimeout()
            onReady()
        }
    }

    private fun deliverReadyOnce() {
        val shouldDeliver = synchronized(lock) {
            if (disposed || readyDelivered) {
                false
            } else {
                readyDelivered = true
                timeoutGeneration += 1L
                true
            }
        }
        if (shouldDeliver) {
            cancelTimeout()
            onReady()
        }
    }

    companion object {
        const val INITIAL_LOAD_HARD_TIMEOUT_MS = 5_000L
        const val VISUAL_COMMIT_TIMEOUT_MS = 1_500L
    }
}
