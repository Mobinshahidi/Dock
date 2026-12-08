package com.nousresearch.dock.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.nousresearch.dock.R

val WixMadefor = FontFamily(Font(R.font.wix_madefor_display, FontWeight.W400))
val RadioCanadaBig = FontFamily(Font(R.font.radio_canada_big, FontWeight.W400))
val SourceCodePro = FontFamily(Font(R.font.source_code_pro, FontWeight.W400))

/**
 * The design system's type scale, verbatim:
 * Display/Headline/Title-LG = Wix Madefor Display 600;
 * Title-MD/Body/Label = Radio Canada Big; Mono = Source Code Pro.
 * Numbers in accents are rendered with these styles' tabular figures where the
 * design asks for `tabular-nums`.
 */
object DockType {
    val displayLg = TextStyle(
        fontFamily = WixMadefor, fontWeight = FontWeight.SemiBold,
        fontSize = 44.sp, lineHeight = 48.sp, letterSpacing = (-0.5).sp,
    )
    val displayLgMobile = TextStyle(
        fontFamily = WixMadefor, fontWeight = FontWeight.SemiBold,
        fontSize = 32.sp, lineHeight = 36.sp, letterSpacing = (-0.25).sp,
    )
    val headlineLg = TextStyle(
        fontFamily = WixMadefor, fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.2).sp,
    )
    val titleLg = TextStyle(
        fontFamily = WixMadefor, fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp, lineHeight = 24.sp,
    )
    val titleMd = TextStyle(
        fontFamily = RadioCanadaBig, fontWeight = FontWeight.Medium,
        fontSize = 16.sp, lineHeight = 22.sp,
    )
    val bodyMd = TextStyle(
        fontFamily = RadioCanadaBig, fontWeight = FontWeight.Normal,
        fontSize = 14.sp, lineHeight = 20.sp,
    )
    val bodySm = TextStyle(
        fontFamily = RadioCanadaBig, fontWeight = FontWeight.Normal,
        fontSize = 13.sp, lineHeight = 18.sp,
    )
    val labelMd = TextStyle(
        fontFamily = RadioCanadaBig, fontWeight = FontWeight.Medium,
        fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.2.sp,
    )
    val labelCaps = TextStyle(
        fontFamily = RadioCanadaBig, fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 2.sp,
    )
    val monoSm = TextStyle(
        fontFamily = SourceCodePro, fontWeight = FontWeight.Normal,
        fontSize = 13.sp, lineHeight = 18.sp,
    )
}

/** Material3 default roles mapped onto the same scale (for M3 components). */
val DockTypography = Typography(
    displayLarge = DockType.displayLg,
    headlineLarge = DockType.headlineLg,
    headlineMedium = DockType.headlineLg,
    titleLarge = DockType.titleLg,
    titleMedium = DockType.titleMd,
    titleSmall = DockType.titleMd,
    bodyLarge = DockType.bodyMd,
    bodyMedium = DockType.bodyMd,
    bodySmall = DockType.bodySm,
    labelLarge = DockType.labelMd,
    labelMedium = DockType.labelMd,
    labelSmall = DockType.labelCaps,
)
