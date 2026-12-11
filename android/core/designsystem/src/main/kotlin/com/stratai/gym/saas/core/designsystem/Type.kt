package com.stratai.gym.saas.core.designsystem

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Barlow Condensed for display and headline roles (bundled static files, SIL OFL 1.1). */
private val display = FontFamily(
    Font(R.font.barlow_condensed_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_condensed_bold, FontWeight.Bold),
)

/** Lexend for body, title and label roles (one bundled variable font, SIL OFL 1.1). */
private val body = FontFamily(
    lexendWeight(FontWeight.Normal),
    lexendWeight(FontWeight.Medium),
    lexendWeight(FontWeight.SemiBold),
)

private fun lexendWeight(weight: FontWeight) = Font(
    R.font.lexend_variable,
    weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

/** Type scale mapped from the prototype's `fontSize` tokens onto Material 3 roles. */
internal val GymTypography = Typography(
    displayLarge = style(display, FontWeight.Bold, 44, 48, -0.5f),
    displayMedium = style(display, FontWeight.Bold, 32, 36, -0.25f),
    displaySmall = style(display, FontWeight.Bold, 28, 32, -0.25f),
    headlineLarge = style(display, FontWeight.Bold, 36, 40, -0.25f),
    headlineMedium = style(display, FontWeight.Bold, 28, 32, -0.25f),
    headlineSmall = style(display, FontWeight.Bold, 24, 28),
    titleLarge = style(body, FontWeight.SemiBold, 18, 24),
    titleMedium = style(body, FontWeight.SemiBold, 16, 22),
    titleSmall = style(body, FontWeight.SemiBold, 14, 20, 0.1f),
    bodyLarge = style(body, FontWeight.Normal, 16, 24),
    bodyMedium = style(body, FontWeight.Normal, 14, 20),
    bodySmall = style(body, FontWeight.Normal, 12, 16),
    labelLarge = style(body, FontWeight.SemiBold, 14, 20, 0.1f),
    labelMedium = style(body, FontWeight.Medium, 12, 16, 0.2f),
    labelSmall = style(body, FontWeight.SemiBold, 11, 16, 0.2f),
)

private fun style(family: FontFamily, weight: FontWeight, size: Int, lineHeight: Int, letterSpacing: Float = 0f) = TextStyle(
    fontFamily = family,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = letterSpacing.sp,
)
