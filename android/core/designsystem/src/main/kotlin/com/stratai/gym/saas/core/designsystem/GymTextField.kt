package com.stratai.gym.saas.core.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.error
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
 * The label is rendered inside the input's decoration, so the label and the input form one accessibility node: screen
 * readers announce the label together with the typed text and the label is not a separate focus stop. Tapping the label
 * focuses the input. [fieldModifier] is applied to
 * the input node, which is where autofill semantics such as `contentType` must live.
 *
 * Password mode hides the text and adds a switch-style toggle; the caller supplies [showPasswordLabel] and
 * [hidePasswordLabel] because this module does not own any strings, and both are required in that mode.
 * [errorMessage] is exposed as the field's error semantics when [isError] is set.
 */
@Composable
fun GymTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    enabled: Boolean = true,
    isError: Boolean = false,
    errorMessage: String? = null,
    isPassword: Boolean = false,
    showPasswordLabel: String = "",
    hidePasswordLabel: String = "",
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    require(!isPassword || (showPasswordLabel.isNotEmpty() && hidePasswordLabel.isNotEmpty())) {
        "Password fields need both a show and a hide label"
    }
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    var passwordVisible by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val borderColor = when {
        isError -> colors.error
        focused -> colors.primary
        else -> colors.outline
    }
    val shape = MaterialTheme.shapes.medium

    Box(modifier.fillMaxWidth()) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            interactionSource = interactionSource,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            visualTransformation = if (isPassword && !passwordVisible) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = fieldModifier
                .fillMaxWidth()
                .semantics { if (isError && errorMessage != null) error(errorMessage) },
            // The label is drawn inside the decoration so it is a child of the input node: the field's merged
            // semantics then carry the label and the typed text together, and a tap on the label focuses the input.
            decorationBox = { innerTextField ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = FieldMinHeight)
                            .background(colors.surfaceContainerLowest, shape)
                            .border(BorderStroke(if (focused || isError) FocusedBorder else RestingBorder, borderColor), shape)
                            .padding(start = 16.dp, end = if (isPassword) FieldMinHeight + 8.dp else 16.dp, top = 12.dp, bottom = 12.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) { innerTextField() }
                }
            },
        )
        if (isPassword) {
            // Sits outside the input node so it stays its own focus stop with its own state.
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .defaultMinSize(minWidth = FieldMinHeight, minHeight = FieldMinHeight)
                    .padding(horizontal = 4.dp)
                    .toggleable(value = passwordVisible, enabled = enabled, role = Role.Switch) { passwordVisible = it },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (passwordVisible) hidePasswordLabel else showPasswordLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.primary,
                )
            }
        }
    }
}
