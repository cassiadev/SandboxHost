package com.cassiadev.sandboxhost.runtime.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewWarmupCoordinatorTest {

    @Test
    fun ensureStartedLaunchesOnlyOnceAndMarksReadyOnCallback() {
        var launchCount = 0
        var completeCallback: (() -> Unit)? = null

        val coordinator = WebViewWarmupCoordinator { onComplete ->
            launchCount += 1
            completeCallback = onComplete
        }

        assertFalse(coordinator.isReady)
        coordinator.ensureStarted()
        coordinator.ensureStarted()
        assertEquals(1, launchCount)
        assertFalse(coordinator.isReady)

        completeCallback?.invoke()
        assertTrue(coordinator.isReady)
    }

    @Test
    fun synchronousCompletionMarksReadyImmediately() {
        var launchCount = 0
        val coordinator = WebViewWarmupCoordinator { onComplete ->
            launchCount += 1
            onComplete()
        }

        coordinator.ensureStarted()
        coordinator.ensureStarted()

        assertEquals(1, launchCount)
        assertTrue(coordinator.isReady)
    }

    @Test
    fun synchronousExceptionMarksReadyWithoutPropagating() {
        val coordinator = WebViewWarmupCoordinator {
            throw IllegalStateException("Unsupported OEM WebView")
        }

        coordinator.ensureStarted()
        assertTrue(coordinator.isReady)
    }
}
