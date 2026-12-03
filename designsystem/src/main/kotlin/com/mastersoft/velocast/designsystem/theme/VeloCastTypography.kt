@file:Suppress("MagicNumber")

package com.mastersoft.velocast.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val VeloCastFontFamily = FontFamily.SansSerif

private val HeadlineStyle = TextStyle(
    fontFamily = VeloCastFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 24.sp,
    lineHeight = 32.sp,
    letterSpacing = 0.sp
)

private val TitleStyle = TextStyle(
    fontFamily = VeloCastFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 20.sp,
    lineHeight = 28.sp,
    letterSpacing = 0.sp
)

private val BodyStyle = TextStyle(
    fontFamily = VeloCastFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 16.sp,
    lineHeight = 24.sp,
    letterSpacing = 0.15.sp
)

private val LabelStyle = TextStyle(
    fontFamily = VeloCastFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 12.sp,
    lineHeight = 16.sp,
    letterSpacing = 0.4.sp
)

/**
 * VeloCast Roboto-based typography scale:
 * - Headline: 24/32 Medium
 * - Title: 20/28 Medium
 * - Body: 16/24 Regular
 * - Label: 12/16 Medium
 */
val VeloCastTypography: Typography = Typography(
    displayLarge = HeadlineStyle,
    displayMedium = HeadlineStyle,
    displaySmall = HeadlineStyle,
    headlineLarge = HeadlineStyle,
    headlineMedium = HeadlineStyle,
    headlineSmall = HeadlineStyle,
    titleLarge = TitleStyle,
    titleMedium = TitleStyle,
    titleSmall = TitleStyle,
    bodyLarge = BodyStyle,
    bodyMedium = BodyStyle,
    bodySmall = BodyStyle,
    labelLarge = LabelStyle,
    labelMedium = LabelStyle,
    labelSmall = LabelStyle
)
