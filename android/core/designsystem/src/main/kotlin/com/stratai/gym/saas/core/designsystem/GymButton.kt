package com.stratai.gym.saas.core.designsystem

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private const val DISABLED_ALPHA = 0.6f
private val ButtonMinHeight = 48.dp

/**
 * Primary button with a 48dp minimum height and the medium theme shape, matching the web button.
 *
 * While [loading] the button is disabled, so a second tap cannot resubmit, and shows a progress indicator
 * followed by [loadingText] (the regular [text] when none is given), announced politely by screen readers.
 * A disabled button is drawn at 60% opacity like on the web.
 */
@Composable
fun GymButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    fillWidth: Boolean = true,
    enabled: Boolean = true,
    loading: Boolean = false,
    loadingText: String? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val sizing = if (fillWidth) modifier.fillMaxWidth() else modifier
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = sizing.defaultMinSize(minHeight = ButtonMinHeight),
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.buttonColors(
            containerColor = scheme.primary,
            contentColor = scheme.onPrimary,
            disabledContainerColor = scheme.primary.copy(alpha = DISABLED_ALPHA),
            disabledContentColor = scheme.onPrimary.copy(alpha = DISABLED_ALPHA),
        ),
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = scheme.onPrimary)
            Spacer(Modifier.size(8.dp))
        }
        Text(if (loading) loadingText ?: text else text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}
