package com.stratai.gym.saas.core.designsystem

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GymComponentsTest {
    @get:Rule
    val rule = createComposeRule()

    private fun passwordField(initial: String = "secret", fieldModifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier) {
        rule.setContent {
            GymTheme {
                var value by remember { mutableStateOf(initial) }
                GymTextField(
                    value = value, onValueChange = { value = it }, label = "Password", isPassword = true,
                    showPasswordLabel = "Show", hidePasswordLabel = "Hide", fieldModifier = fieldModifier,
                )
            }
        }
    }

    @Test
    fun passwordToggleFlipsVisualTransformation() {
        passwordField()
        rule.onNode(hasSetTextAction()).assertTextEquals("Password", "\u2022\u2022\u2022\u2022\u2022\u2022")
        rule.onNodeWithText("Show").performClick()
        rule.onNode(hasSetTextAction()).assertTextEquals("Password", "secret")
        rule.onNodeWithText("Hide").assertExists()
    }

    @Test
    fun labelAndInputShareOneNodeWithoutContentDescriptionOverride() {
        passwordField()
        val node = rule.onNode(hasSetTextAction()).fetchSemanticsNode()
        assertFalse(node.config.contains(SemanticsProperties.ContentDescription))
        assertTrue(node.config[SemanticsProperties.Text].any { it.text == "Password" })
    }

    @Test
    fun contentTypeLandsOnTheInputNode() {
        passwordField(fieldModifier = androidx.compose.ui.Modifier.semantics { contentType = ContentType.Password })
        rule.onNode(hasSetTextAction() and SemanticsMatcher.expectValue(SemanticsProperties.ContentType, ContentType.Password)).assertExists()
    }

    @Test
    fun buttonShowsLoadingTextAndIsDisabledWhileLoading() {
        rule.setContent { GymTheme { GymButton(text = "Sign in", onClick = {}, loading = true, loadingText = "Signing in...") } }
        rule.onNodeWithText("Signing in...").assertIsNotEnabled()
        rule.onNodeWithText("Sign in").assertDoesNotExist()
    }

    @Test
    fun buttonIsEnabledWhenIdle() {
        var clicks = 0
        rule.setContent { GymTheme { GymButton(text = "Sign in", onClick = { clicks++ }) } }
        rule.onNodeWithText("Sign in").assertIsEnabled().performClick()
        assertTrue(clicks == 1)
    }
}
