package com.stratai.gym.saas.core.designsystem

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// The prototype uses Barlow Condensed (display/headline) and Lexend (body). The font files are bundled with
// the branding work; until then the system sans-serif family is used with the prototype sizes and weights.
private val display = FontFamily.SansSerif
private val body = FontFamily.SansSerif

/** Type scale mapped from the prototype's `fontSize` tokens onto Material 3 roles. */
internal val GymTypography = Typography(
    displayLarge = style(display, FontWeight.Bold, 44, 48, -0.5f),
    displayMedium = style(display, FontWeight.Bold, 32, 36, -0.25f),
    headlineLarge = style(display, FontWeight.Bold, 36, 40, -0.25f),
    headlineMedium = style(display, FontWeight.Bold, 28, 32, -0.25f),
    headlineSmall = style(display, FontWeight.Bold, 24, 28),
    titleLarge = style(body, FontWeight.SemiBold, 18, 24),
    titleMedium = style(body, FontWeight.SemiBold, 16, 22),
    bodyMedium = style(body, FontWeight.Normal, 14, 20),
    bodySmall = style(body, FontWeight.Normal, 12, 16),
    labelLarge = style(body, FontWeight.SemiBold, 14, 20, 0.1f),
    labelSmall = style(body, FontWeight.SemiBold, 11, 16, 0.2f),
)

private fun style(family: FontFamily, weight: FontWeight, size: Int, lineHeight: Int, letterSpacing: Float = 0f) = TextStyle(
    fontFamily = family,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = letterSpacing.sp,
)
