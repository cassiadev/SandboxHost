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
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cassiadev.sandboxhost.contract.BlockedSecurityEvent
import com.cassiadev.sandboxhost.contract.SecurityBlockCategory
import com.cassiadev.sandboxhost.ui.theme.SandboxHostTheme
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

    @Test
    fun emptyStateDisplaysGuidanceAndHidesClearAllButton() {
        composeRule.setContent {
            SandboxHostTheme {
                BlockedEventsDialog(
                    events = emptyList(),
                    onBringToFront = {},
                    onDismissEvent = {},
                    onClearAll = {},
                    onDismissDialog = {},
                )
            }
        }

        composeRule.onNodeWithText("아직 차단된 보안 위협이 없습니다").assertIsDisplayed()
        composeRule.onNodeWithText("0건").assertIsDisplayed()
        composeRule.onNodeWithText("모두 비우기").assertDoesNotExist()
    }

    @Test
    fun nextWindowButtonCyclesAcrossAllThreeEventsWithoutPingPong() {
        var events by mutableStateOf(
            listOf(
                sampleEvent(3, SecurityBlockCategory.PATH_TRAVERSAL),
                sampleEvent(2, SecurityBlockCategory.SCHEME_OR_NAVIGATION),
                sampleEvent(1, SecurityBlockCategory.CSP_POLICY),
            ),
        )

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
                    onDismissDialog = {},
                )
            }
        }

        composeRule.onNodeWithTag("blocked_front_title")
            .assertTextContains("#3", substring = true)

        composeRule.onNodeWithText("다음 창 앞으로").performClick()
        composeRule.onNodeWithTag("blocked_front_title")
            .assertTextContains("#2", substring = true)

        composeRule.onNodeWithText("다음 창 앞으로").performClick()
        composeRule.onNodeWithTag("blocked_front_title")
            .assertTextContains("#1", substring = true)

        composeRule.onNodeWithText("다음 창 앞으로").performClick()
        composeRule.onNodeWithTag("blocked_front_title")
            .assertTextContains("#3", substring = true)
    }

    @Test
    fun chipSelectionDismissAndClearAllUpdateDeckState() {
        var events by mutableStateOf(
            listOf(
                sampleEvent(3, SecurityBlockCategory.PATH_TRAVERSAL),
                sampleEvent(2, SecurityBlockCategory.SCHEME_OR_NAVIGATION),
                sampleEvent(1, SecurityBlockCategory.CSP_POLICY),
            ),
        )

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
                    onDismissDialog = {},
                )
            }
        }

        // Bring #1 forward via selector chip
        composeRule.onNodeWithTag("blocked_chip_1").performClick()
        composeRule.onNodeWithTag("blocked_front_title")
            .assertTextContains("#1", substring = true)

        // Dismiss #1 via close button on its title bar
        composeRule.onNodeWithTag("blocked_dismiss_1").performClick()
        composeRule.onNodeWithText("2건").assertIsDisplayed()
        composeRule.onNodeWithTag("blocked_card_1").assertDoesNotExist()

        // Clear all remaining events
        composeRule.onNodeWithText("모두 비우기").performClick()
        composeRule.onNodeWithText("0건").assertIsDisplayed()
        composeRule.onNodeWithText("아직 차단된 보안 위협이 없습니다").assertIsDisplayed()
    }
}
