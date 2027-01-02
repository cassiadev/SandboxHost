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
        val coordinator = WebViewWarmupCoordinator()

        assertFalse(coordinator.isReady)
        coordinator.ensureStarted { onComplete ->
            launchCount += 1
            completeCallback = onComplete
        }
        coordinator.ensureStarted {
            launchCount += 1
        }
        assertEquals(1, launchCount)
        assertFalse(coordinator.isReady)

        completeCallback?.invoke()
        assertTrue(coordinator.isReady)
    }

    @Test
    fun synchronousCompletionMarksReadyImmediately() {
        var launchCount = 0
        val coordinator = WebViewWarmupCoordinator()

        coordinator.ensureStarted { onComplete ->
            launchCount += 1
            onComplete()
        }
        coordinator.ensureStarted { onComplete ->
            launchCount += 1
            onComplete()
        }

        assertEquals(1, launchCount)
        assertTrue(coordinator.isReady)
    }

    @Test
    fun synchronousExceptionMarksReadyWithoutPropagating() {
        val coordinator = WebViewWarmupCoordinator()

        coordinator.ensureStarted {
            throw IllegalStateException("Unsupported OEM WebView")
        }

        assertTrue(coordinator.isReady)
    }
}
