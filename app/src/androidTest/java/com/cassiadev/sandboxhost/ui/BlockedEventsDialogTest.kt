package com.cassiadev.sandboxhost.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cassiadev.sandboxhost.contract.BlockedSecurityEvent
import com.cassiadev.sandboxhost.contract.SecurityBlockCategory
import com.cassiadev.sandboxhost.ui.theme.SandboxHostTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BlockedEventsDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleEvent(
        id: Long,
        category: SecurityBlockCategory = SecurityBlockCategory.EXTERNAL_REQUEST,
    ): BlockedSecurityEvent = BlockedSecurityEvent(
        id = id,
        appId = "qa-lab",
        target = "https://evil.example/event-$id",
        category = category,
        detail = "Blocked detail #$id",
        timestampMillis = 1_700_000_000_000L + id * 1_000L,
    )

    private fun threeSampleEvents(): List<BlockedSecurityEvent> = listOf(
        sampleEvent(3, SecurityBlockCategory.PATH_TRAVERSAL),
        sampleEvent(2, SecurityBlockCategory.SCHEME_OR_NAVIGATION),
        sampleEvent(1, SecurityBlockCategory.CSP_POLICY),
    )

    private fun setStatefulDialogContent(
        initialEvents: List<BlockedSecurityEvent>,
        onDismissDialog: () -> Unit = {},
    ) {
        var events by mutableStateOf(initialEvents)
        composeRule.setContent {
            SandboxHostTheme {
                BlockedEventsDialog(
                    events = events,
                    onBringToFront = { targetId ->
                        val target = events.firstOrNull { it.id == targetId }
                        if (target != null) {
                            events = listOf(target) + events.filterNot { it.id == targetId }
                        }
                    },
                    onDismissEvent = { id -> events = events.filterNot { it.id == id } },
                    onClearAll = { events = emptyList() },
                    onDismissDialog = onDismissDialog,
                )
            }
        }
    }

    @Test
    fun emptyStateDisplaysGuidanceAndHidesClearAllButton() {
        setStatefulDialogContent(emptyList())

        composeRule.onNodeWithText("아직 차단된 보안 위협이 없습니다").assertIsDisplayed()
        composeRule.onNodeWithText("0건").assertIsDisplayed()
        composeRule.onNodeWithText("모두 비우기").assertDoesNotExist()
        composeRule.onNodeWithText("다음 창 앞으로").assertDoesNotExist()
    }

    @Test
    fun nextWindowButtonCyclesAcrossAllThreeEventsWithoutPingPong() {
        setStatefulDialogContent(threeSampleEvents())

        composeRule.onNodeWithTag(BlockedEventsTestTags.FRONT_TITLE)
            .assertTextContains("#3", substring = true)

        composeRule.onNodeWithText("다음 창 앞으로").performClick()
        composeRule.onNodeWithTag(BlockedEventsTestTags.FRONT_TITLE)
            .assertTextContains("#2", substring = true)

        composeRule.onNodeWithText("다음 창 앞으로").performClick()
        composeRule.onNodeWithTag(BlockedEventsTestTags.FRONT_TITLE)
            .assertTextContains("#1", substring = true)

        composeRule.onNodeWithText("다음 창 앞으로").performClick()
        composeRule.onNodeWithTag(BlockedEventsTestTags.FRONT_TITLE)
            .assertTextContains("#3", substring = true)
    }

    @Test
    fun tappingBackCardTitleBarBringsCardForwardUnderGraphicsLayerTransform() {
        setStatefulDialogContent(threeSampleEvents())

        composeRule.onNodeWithTag(BlockedEventsTestTags.FRONT_TITLE)
            .assertTextContains("#3", substring = true)

        // Tap exposed peek title bar of card #2 (positioned via graphicsLayer translationY).
        // Parent back-card is clickable (merges descendants), so locate the title bar in the unmerged tree.
        composeRule.onNodeWithTag(BlockedEventsTestTags.titleBar(2), useUnmergedTree = true).performClick()
        composeRule.onNodeWithTag(BlockedEventsTestTags.FRONT_TITLE)
            .assertTextContains("#2", substring = true)

        // Tap exposed peek title bar of card #1
        composeRule.onNodeWithTag(BlockedEventsTestTags.titleBar(1), useUnmergedTree = true).performClick()
        composeRule.onNodeWithTag(BlockedEventsTestTags.FRONT_TITLE)
            .assertTextContains("#1", substring = true)
    }

    @Test
    fun swipingFrontCardPastThresholdDismissesEventAndPromotesNextCard() {
        setStatefulDialogContent(threeSampleEvents())

        composeRule.onNodeWithTag(BlockedEventsTestTags.card(3)).performTouchInput {
            swipeRight(
                startX = centerX * 0.25f,
                endX = width.toFloat(),
                durationMillis = 200,
            )
        }

        composeRule.onNodeWithTag(BlockedEventsTestTags.card(3)).assertDoesNotExist()
        composeRule.onNodeWithText("2건").assertIsDisplayed()
        composeRule.onNodeWithTag(BlockedEventsTestTags.FRONT_TITLE)
            .assertTextContains("#2", substring = true)
    }

    @Test
    fun shortSwipeBelowThresholdSnapsBackWithoutDismissingCard() {
        setStatefulDialogContent(threeSampleEvents())

        composeRule.onNodeWithTag(BlockedEventsTestTags.card(3)).performTouchInput {
            swipeRight(
                startX = centerX,
                endX = centerX + 36.dp.toPx(),
                durationMillis = 150,
            )
        }

        composeRule.onNodeWithTag(BlockedEventsTestTags.card(3)).assertIsDisplayed()
        composeRule.onNodeWithText("3건").assertIsDisplayed()
        composeRule.onNodeWithTag(BlockedEventsTestTags.FRONT_TITLE)
            .assertTextContains("#3", substring = true)
    }

    @Test
    fun chipSelectionDismissAndClearAllUpdateDeckState() {
        var dismissedDialog = false
        setStatefulDialogContent(
            initialEvents = threeSampleEvents(),
            onDismissDialog = { dismissedDialog = true },
        )

        // Bring #1 forward via selector chip
        composeRule.onNodeWithTag(BlockedEventsTestTags.chip(1)).performClick()
        composeRule.onNodeWithTag(BlockedEventsTestTags.FRONT_TITLE)
            .assertTextContains("#1", substring = true)

        // Dismiss #1 via close button on its title bar
        composeRule.onNodeWithTag(BlockedEventsTestTags.dismiss(1)).performClick()
        composeRule.onNodeWithText("2건").assertIsDisplayed()
        composeRule.onNodeWithTag(BlockedEventsTestTags.card(1)).assertDoesNotExist()

        // Clear all remaining events
        composeRule.onNodeWithText("모두 비우기").performClick()
        composeRule.onNodeWithText("0건").assertIsDisplayed()
        composeRule.onNodeWithText("아직 차단된 보안 위협이 없습니다").assertIsDisplayed()

        // Close dialog button invokes callback
        composeRule.onNodeWithText("닫기").performClick()
        assertTrue(dismissedDialog)
    }
}
