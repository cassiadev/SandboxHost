package com.cassiadev.sandboxhost.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cassiadev.sandboxhost.capability.CapabilityDispatcher
import com.cassiadev.sandboxhost.capability.InMemoryKeyValueStore
import com.cassiadev.sandboxhost.capability.IsolatedStorage
import com.cassiadev.sandboxhost.capability.MediaStoreSaver
import com.cassiadev.sandboxhost.capability.PendingImageEntry
import com.cassiadev.sandboxhost.capability.PendingImageStore
import com.cassiadev.sandboxhost.contract.HostIntent
import com.cassiadev.sandboxhost.contract.MiniAppPhase
import com.cassiadev.sandboxhost.model.RuntimeTerminationReason
import com.cassiadev.sandboxhost.presentation.HostViewModel
import com.cassiadev.sandboxhost.registry.BuiltInMiniAppRegistry
import com.cassiadev.sandboxhost.ui.theme.SandboxHostTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HostScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createTestViewModel(): HostViewModel {
        val dispatcher = CapabilityDispatcher(
            isolatedStorage = IsolatedStorage(InMemoryKeyValueStore()),
            mediaStoreSaver = MediaStoreSaver(InMemoryPendingImageStore()),
        )
        return HostViewModel(
            registry = BuiltInMiniAppRegistry(),
            capabilityDispatcher = dispatcher,
        )
    }

    @Test
    fun launcherShowsBuiltInAppsNavigatesToUnsupportedRnAndReturnsHome() {
        val viewModel = createTestViewModel()

        composeRule.setContent {
            SandboxHostTheme {
                HostScreen(viewModel = viewModel)
            }
        }

        composeRule.onNodeWithText("미니앱 샌드박스 런처").assertIsDisplayed()
        composeRule.onNodeWithTag("top_phase_badge").assertTextContains("대기")
        composeRule.onNodeWithTag("launcher_card_qa-lab").assertIsDisplayed()
        composeRule.onNodeWithTag("launcher_card_qa-lab-b").assertIsDisplayed()
        composeRule.onNodeWithTag("launcher_card_rn-demo-placeholder").assertIsDisplayed()

        // Launch Phase 2 RN placeholder -> UnsupportedRuntime UI
        composeRule.onNodeWithTag("launcher_card_rn-demo-placeholder").performClick()
        composeRule.onNodeWithTag("top_phase_badge").assertTextContains("미지원 런타임")
        composeRule.onNodeWithText("Phase 2 예정 런타임 (REACT_NATIVE)").assertIsDisplayed()

        // Tap top home title -> returns to Idle launcher
        composeRule.onNodeWithTag("top_home_title").performClick()
        composeRule.onNodeWithTag("top_phase_badge").assertTextContains("대기")
        composeRule.onNodeWithText("미니앱 샌드박스 런처").assertIsDisplayed()
    }

    @Test
    fun blockedBadgeOpensInspectorCyclesEventsAndClearsCount() {
        val viewModel = createTestViewModel()

        composeRule.setContent {
            SandboxHostTheme {
                HostScreen(viewModel = viewModel)
            }
        }

        composeRule.onNodeWithTag("launcher_card_qa-lab").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            viewModel.uiState.value.phase is MiniAppPhase.Running
        }

        composeRule.runOnUiThread {
            viewModel.onIntent(
                HostIntent.SecurityEventBlocked("csp:Refused to connect to 'https://example.com/exfil'"),
            )
            viewModel.onIntent(
                HostIntent.SecurityEventBlocked("nav:intent://settings#Intent;end"),
            )
            viewModel.onIntent(
                HostIntent.SecurityEventBlocked("path-traversal:https://qa-lab.sandboxhost.local/%252e%252e/qa-lab-b/index.html"),
            )
        }

        composeRule.onNodeWithTag("top_blocked_badge").assertTextContains("차단 3", substring = true)
        composeRule.onNodeWithTag("top_blocked_badge").performClick()

        composeRule.onNodeWithText("차단된 보안 이벤트").assertIsDisplayed()
        composeRule.onNodeWithText("3건").assertIsDisplayed()
        composeRule.onNodeWithTag("blocked_front_title").assertTextContains("#3", substring = true)

        composeRule.onNodeWithText("다음 창 앞으로").performClick()
        composeRule.onNodeWithTag("blocked_front_title").assertTextContains("#2", substring = true)

        composeRule.onNodeWithText("다음 창 앞으로").performClick()
        composeRule.onNodeWithTag("blocked_front_title").assertTextContains("#1", substring = true)

        composeRule.onNodeWithText("모두 비우기").performClick()
        composeRule.onNodeWithText("0건").assertIsDisplayed()

        composeRule.onNodeWithText("닫기").performClick()
        composeRule.onNodeWithTag("top_blocked_badge").assertTextContains("차단 0", substring = true)
    }

    @Test
    fun crashRecoveryOverlayAppearsOnTerminationAndRemountsOnRecover() {
        val viewModel = createTestViewModel()

        composeRule.setContent {
            SandboxHostTheme {
                HostScreen(viewModel = viewModel)
            }
        }

        composeRule.onNodeWithTag("launcher_card_qa-lab").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            viewModel.uiState.value.phase is MiniAppPhase.Running
        }

        composeRule.runOnUiThread {
            viewModel.onIntent(
                HostIntent.RuntimeTerminated(
                    RuntimeTerminationReason(
                        didCrash = true,
                        detail = "Simulated renderer OOM",
                    ),
                ),
            )
        }

        composeRule.onNodeWithTag("top_phase_badge").assertTextContains("크래시 격리")
        composeRule.onNodeWithText("미니앱 렌더러가 비정상 종료되었습니다").assertIsDisplayed()
        composeRule.onNodeWithText("didCrash=true · Simulated renderer OOM").assertIsDisplayed()

        val crashedGeneration = viewModel.uiState.value.runtimeGeneration
        composeRule.onNodeWithTag("crash_recover_button").performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            val state = viewModel.uiState.value
            state.phase is MiniAppPhase.Running && state.runtimeGeneration == crashedGeneration + 1
        }
        composeRule.onNodeWithTag("top_phase_badge").assertTextContains("실행 중")
    }

    private class InMemoryPendingImageStore : PendingImageStore {
        private var seq = 0

        override fun createPendingPng(displayName: String, relativePath: String): PendingImageEntry {
            val id = ++seq
            return object : PendingImageEntry {
                override val uri: String = "content://media/external_primary/images/media/$id"
                override fun writeBytes(bytes: ByteArray) = Unit
                override fun markPublished() = Unit
                override fun delete() = Unit
            }
        }
    }
}
