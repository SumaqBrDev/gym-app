package com.stratai.gym.saas.core.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

private val FieldMinHeight = 48.dp
private val RestingBorder = 1.dp
private val FocusedBorder = 2.dp

/**
 * Single-line text field with its label above the input, matching the web form fields: 48dp minimum height,
 * medium theme shape, 1dp outline border that becomes a 2dp primary border on focus, lowest-container fill.
 *
 * Password mode hides the text and adds a toggle; the caller supplies [showPasswordLabel] and [hidePasswordLabel]
 * because this module does not own any strings. The field is announced with [label] by screen readers.
 */
@Composable
fun GymTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    isPassword: Boolean = false,
    showPasswordLabel: String = "",
    hidePasswordLabel: String = "",
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val borderColor = when {
        isError -> colors.error
        focused -> colors.primary
        else -> colors.outline
    }
    val shape = MaterialTheme.shapes.medium

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            interactionSource = interactionSource,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            visualTransformation = if (isPassword && !passwordVisible) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            decorationBox = { innerTextField ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = FieldMinHeight)
                        .background(colors.surfaceContainerLowest, shape)
                        .border(BorderStroke(if (focused || isError) FocusedBorder else RestingBorder, borderColor), shape)
                        .padding(start = 16.dp, end = if (isPassword) 4.dp else 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).padding(vertical = 12.dp)) { innerTextField() }
                    if (isPassword) {
                        val toggle = if (passwordVisible) hidePasswordLabel else showPasswordLabel
                        Box(
                            Modifier
                                .defaultMinSize(minWidth = FieldMinHeight, minHeight = FieldMinHeight)
                                .clickable(role = Role.Button) { passwordVisible = !passwordVisible }
                                .padding(horizontal = 8.dp)
                                .semantics { contentDescription = toggle },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(toggle, style = MaterialTheme.typography.labelLarge, color = colors.primary)
                        }
                    }
                }
            },
        )
    }
}
