package com.stratai.gym.saas.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.SemanticsMatcher
import com.stratai.gym.saas.core.auth.RecheckState
import com.stratai.gym.saas.core.designsystem.GymTheme
import com.stratai.gym.saas.core.network.session.BlockReason
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BlockedScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private var rechecks = 0
    private var signOuts = 0

    private fun show(reason: BlockReason, recheckState: RecheckState = RecheckState.IDLE) {
        rule.setContent {
            GymTheme { BlockedScreen(reason, recheckState, onSignOut = { signOuts++ }, onRecheck = { rechecks++ }) }
        }
    }

    private fun has(text: String) = rule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun pendingShowsCheckAgainAndSignOutAndForwardsTheTaps() {
        show(BlockReason.ACCOUNT_PENDING_APPROVAL)

        rule.onNodeWithText("Waiting for approval").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("Check again").assertIsEnabled().performClick()
        rule.onNodeWithText("Sign out").performClick()

        assertEquals(1, rechecks)
        assertEquals(1, signOuts)
    }

    @Test
    fun whileCheckingTheButtonIsDisabledAndSaysSo() {
        show(BlockReason.ACCOUNT_PENDING_APPROVAL, RecheckState.CHECKING)

        rule.onNodeWithText("Checking...").assertIsNotEnabled()
        assertEquals(false, has("Check again"))
    }

    @Test
    fun aCheckThatCameBackStillPendingSaysSo() {
        show(BlockReason.ACCOUNT_PENDING_APPROVAL, RecheckState.STILL_BLOCKED)

        rule.onNodeWithText("Still waiting for approval. Try again later.").assertExists()
        rule.onNodeWithText("Check again").assertIsEnabled()
    }

    @Test
    fun rejectedOffersOnlySignOut() {
        show(BlockReason.ACCOUNT_REJECTED)

        rule.onNodeWithText("Request declined").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("Sign out").performClick()

        assertEquals(1, signOuts)
        assertEquals(false, has("Check again"))
    }

    @Test
    fun aGymDenialKeepsTheGenericBlockedScreen() {
        show(BlockReason.GYM_EXPIRED)

        rule.onNodeWithText("Access unavailable").assertExists()
        assertEquals(false, has("Check again"))
    }
}
