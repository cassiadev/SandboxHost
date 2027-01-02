package com.cassiadev.sandboxhost.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import com.cassiadev.sandboxhost.model.SecurityBlockCategory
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

    private fun waitUntilAppRunning(viewModel: HostViewModel, expectedAppId: String) {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            val phase = viewModel.uiState.value.phase
            phase is MiniAppPhase.Running && phase.manifest.appId == expectedAppId
        }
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
        composeRule.onNodeWithTag(HostScreenTestTags.TOP_PHASE_BADGE).assertTextContains("대기")
        composeRule.onNodeWithTag(HostScreenTestTags.launcherCard("qa-lab")).assertIsDisplayed()
        composeRule.onNodeWithTag(HostScreenTestTags.launcherCard("qa-lab-b")).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(HostScreenTestTags.launcherCard("rn-demo-placeholder"))
            .performScrollTo()
            .assertIsDisplayed()

        // Launch Phase 2 RN placeholder -> UnsupportedRuntime UI
        composeRule.onNodeWithTag(HostScreenTestTags.launcherCard("rn-demo-placeholder")).performClick()
        composeRule.onNodeWithTag(HostScreenTestTags.TOP_PHASE_BADGE).assertTextContains("미지원 런타임")
        composeRule.onNodeWithText("Phase 2 예정 런타임 (REACT_NATIVE)").assertIsDisplayed()

        // Tap top home title -> returns to Idle launcher
        composeRule.onNodeWithTag(HostScreenTestTags.TOP_HOME_TITLE).performClick()
        composeRule.onNodeWithTag(HostScreenTestTags.TOP_PHASE_BADGE).assertTextContains("대기")
        composeRule.onNodeWithText("미니앱 샌드박스 런처").assertIsDisplayed()
    }

    @Test
    fun unsupportedRuntimeSwitchButtonLaunchesFallbackWebMiniApp() {
        val viewModel = createTestViewModel()

        composeRule.setContent {
            SandboxHostTheme {
                HostScreen(viewModel = viewModel)
            }
        }

        composeRule.onNodeWithTag(HostScreenTestTags.launcherCard("rn-demo-placeholder"))
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag(HostScreenTestTags.TOP_PHASE_BADGE).assertTextContains("미지원 런타임")

        composeRule.onNodeWithTag(HostScreenTestTags.UNSUPPORTED_SWITCH_WEB_BUTTON).performClick()
        waitUntilAppRunning(viewModel, expectedAppId = "qa-lab")
        composeRule.onNodeWithTag(HostScreenTestTags.TOP_PHASE_BADGE).assertTextContains("실행 중")
    }

    @Test
    fun switchingMiniAppViaTopChipResetsBlockedCountAndLoadsNewApp() {
        val viewModel = createTestViewModel()

        composeRule.setContent {
            SandboxHostTheme {
                HostScreen(viewModel = viewModel)
            }
        }

        composeRule.onNodeWithTag(HostScreenTestTags.launcherCard("qa-lab")).performClick()
        waitUntilAppRunning(viewModel, expectedAppId = "qa-lab")

        composeRule.runOnUiThread {
            viewModel.onIntent(HostIntent.SecurityEventBlocked("https://evil.example/exfil"))
        }
        composeRule.onNodeWithTag(HostScreenTestTags.TOP_BLOCKED_BADGE).assertTextContains("차단 1", substring = true)

        composeRule.onNodeWithTag(HostScreenTestTags.topAppChip("qa-lab-b"))
            .performScrollTo()
            .performClick()
        waitUntilAppRunning(viewModel, expectedAppId = "qa-lab-b")

        composeRule.onNodeWithTag(HostScreenTestTags.TOP_PHASE_BADGE).assertTextContains("실행 중")
        composeRule.onNodeWithTag(HostScreenTestTags.TOP_BLOCKED_BADGE).assertTextContains("차단 0", substring = true)
    }

    @Test
    fun blockedBadgeOpensInspectorCyclesEventsAndClearsCount() {
        val viewModel = createTestViewModel()

        composeRule.setContent {
            SandboxHostTheme {
                HostScreen(viewModel = viewModel)
            }
        }

        composeRule.onNodeWithTag(HostScreenTestTags.launcherCard("qa-lab")).performClick()
        waitUntilAppRunning(viewModel, expectedAppId = "qa-lab")

        composeRule.runOnUiThread {
            viewModel.onIntent(
                HostIntent.SecurityEventBlocked(
                    target = "Refused to connect to 'https://example.com/exfil'",
                    category = SecurityBlockCategory.CSP_POLICY,
                ),
            )
            viewModel.onIntent(
                HostIntent.SecurityEventBlocked(
                    target = "intent://settings#Intent;end",
                    category = SecurityBlockCategory.SCHEME_OR_NAVIGATION,
                ),
            )
            viewModel.onIntent(
                HostIntent.SecurityEventBlocked(
                    target = "https://qa-lab.sandboxhost.local/%252e%252e/qa-lab-b/index.html",
                    category = SecurityBlockCategory.PATH_TRAVERSAL,
                ),
            )
        }

        composeRule.onNodeWithTag(HostScreenTestTags.TOP_BLOCKED_BADGE).assertTextContains("차단 3", substring = true)
        composeRule.onNodeWithTag(HostScreenTestTags.TOP_BLOCKED_BADGE).performClick()

        composeRule.onNodeWithText("차단된 보안 이벤트").assertIsDisplayed()
        composeRule.onNodeWithText("3건").assertIsDisplayed()
        composeRule.onNodeWithTag(BlockedEventsTestTags.FRONT_TITLE).assertTextContains("#3", substring = true)

        composeRule.onNodeWithText("다음 창 앞으로").performClick()
        composeRule.onNodeWithTag(BlockedEventsTestTags.FRONT_TITLE).assertTextContains("#2", substring = true)

        composeRule.onNodeWithText("다음 창 앞으로").performClick()
        composeRule.onNodeWithTag(BlockedEventsTestTags.FRONT_TITLE).assertTextContains("#1", substring = true)

        composeRule.onNodeWithText("모두 비우기").performClick()
        composeRule.onNodeWithText("0건").assertIsDisplayed()

        composeRule.onNodeWithText("닫기").performClick()
        composeRule.onNodeWithTag(HostScreenTestTags.TOP_BLOCKED_BADGE).assertTextContains("차단 0", substring = true)
    }

    @Test
    fun crashRecoveryOverlayAppearsOnTerminationAndRemountsOnRecover() {
        val viewModel = createTestViewModel()

        composeRule.setContent {
            SandboxHostTheme {
                HostScreen(viewModel = viewModel)
            }
        }

        composeRule.onNodeWithTag(HostScreenTestTags.launcherCard("qa-lab")).performClick()
        waitUntilAppRunning(viewModel, expectedAppId = "qa-lab")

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

        composeRule.onNodeWithTag(HostScreenTestTags.TOP_PHASE_BADGE).assertTextContains("크래시 격리")
        composeRule.onNodeWithText("미니앱 렌더러가 비정상 종료되었습니다").assertIsDisplayed()
        composeRule.onNodeWithText("didCrash=true · Simulated renderer OOM").assertIsDisplayed()

        val crashedGeneration = viewModel.uiState.value.runtimeGeneration
        composeRule.onNodeWithTag(HostScreenTestTags.CRASH_RECOVER_BUTTON).performClick()

        composeRule.waitUntil(timeoutMillis = 10_000) {
            val state = viewModel.uiState.value
            state.phase is MiniAppPhase.Running && state.runtimeGeneration == crashedGeneration + 1
        }
        composeRule.onNodeWithTag(HostScreenTestTags.TOP_PHASE_BADGE).assertTextContains("실행 중")
    }

    @Test
    fun darkThemeMiniAppLaunchAndSwitchCompletesVisualCommitAndDismissesLoadingCover() {
        val viewModel = createTestViewModel()

        composeRule.setContent {
            SandboxHostTheme(darkTheme = true, dynamicColor = false) {
                HostScreen(viewModel = viewModel)
            }
        }

        composeRule.onNodeWithTag(HostScreenTestTags.launcherCard("qa-lab")).performClick()
        waitUntilAppRunning(viewModel, expectedAppId = "qa-lab")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag(HostScreenTestTags.RUNTIME_LOADING_COVER)
                .fetchSemanticsNodes()
                .isEmpty()
        }

        composeRule.onNodeWithTag(HostScreenTestTags.topAppChip("qa-lab-b"))
            .performScrollTo()
            .performClick()
        waitUntilAppRunning(viewModel, expectedAppId = "qa-lab-b")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag(HostScreenTestTags.RUNTIME_LOADING_COVER)
                .fetchSemanticsNodes()
                .isEmpty()
        }
    }

    @Test
    fun lightThemeMiniAppLaunchCompletesVisualCommitAndDismissesLoadingCover() {
        val viewModel = createTestViewModel()

        composeRule.setContent {
            SandboxHostTheme(darkTheme = false, dynamicColor = false) {
                HostScreen(viewModel = viewModel)
            }
        }

        composeRule.onNodeWithTag(HostScreenTestTags.launcherCard("qa-lab")).performClick()
        waitUntilAppRunning(viewModel, expectedAppId = "qa-lab")
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag(HostScreenTestTags.RUNTIME_LOADING_COVER)
                .fetchSemanticsNodes()
                .isEmpty()
        }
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
