package com.legion.orion.rebuild.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.R

object OrionColors {
    val bg = Color.Black
    val deskBg = Color(0xFF0B0B0C)
    val surface1 = Color(0xFF1C1C1E)
    val surface2 = Color(0xFF2C2C2E)
    val surface3 = Color(0xFF3A3A3C)
    val surface4 = Color(0xFF48484A)
    val segmentSelected = Color(0xFF636366)
    val glassSolid = Color(0xF5242427)
    val glass = Color(0xD6242427)
    val separator = Color(0xFF545458).copy(alpha = 0.60f)
    val label = Color.White
    val secondaryLabel = Color(0xFFEBEBF5).copy(alpha = 0.68f)

    /** Accessible filled blue button background (4.93:1 with white label). */
    val accentFill = Color(0xFF006CE0)
    /** Rings, progress indicators, active tracks and selection borders. */
    val accent = Color(0xFF0A84FF)
    /** Accessible blue links and interactive text on dark cards (>= 6.85:1 on surface2). */
    val accentText = Color(0xFF64B5FF)
    val accentTint = accent.copy(alpha = 0.20f)
    val running = accent
    val needsYou = Color(0xFFFF9F0A)
    val needsYouText = Color(0xFFFFB340)
    val finished = Color(0xFF30D158)
    val failed = Color(0xFFFF453A)
    val failedText = Color(0xFFFF6961)
    val interrupted = Color(0xFF8E8E93)
    val agentChange = Color(0xFF5E5CE6)
    val agentChangeText = Color(0xFFA7A6FF)

    val projectColors = listOf(
        Color(0xFF64D2FF), Color(0xFFBF5AF2), Color(0xFFFFD60A), finished,
        needsYou, Color(0xFFFF6482), agentChange,
    )

    val keyword = Color(0xFFFF7AB2)
    val string = Color(0xFFFC6A5D)
    val function = Color(0xFF67B7A4)
    val type = Color(0xFF5DD8FF)
    val decorator = Color(0xFFD0BF69)
    val comment = Color(0xFF7F8C98)
    val diffAdded = finished.copy(alpha = 0.16f)
    val diffRemoved = failed.copy(alpha = 0.16f)
}

object OrionType {
    // Set the font's actual variation axis as well as Compose's family-matching weight.
    @OptIn(ExperimentalTextApi::class)
    private fun variableFont(resource: Int, weight: FontWeight) = Font(
        resId = resource,
        weight = weight,
        variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
    )

    val inter = FontFamily(
        variableFont(R.font.inter, FontWeight.Normal),
        variableFont(R.font.inter, FontWeight.Medium),
        variableFont(R.font.inter, FontWeight.SemiBold),
        variableFont(R.font.inter, FontWeight.Bold),
    )
    val jetBrainsMono = FontFamily(
        variableFont(R.font.jetbrains_mono, FontWeight.Normal),
        variableFont(R.font.jetbrains_mono, FontWeight.Medium),
    )

    val body = TextStyle(
        fontFamily = inter,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        letterSpacing = (-0.01).em,
    )
    val largeTitle = body.copy(fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em)
    val sheetTitle = body.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold)
    val rowTitle = body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    val secondary = body.copy(fontSize = 13.sp, color = OrionColors.secondaryLabel)
    val section = secondary.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.03.em)
    val code = body.copy(fontFamily = jetBrainsMono, fontSize = 12.5.sp, lineHeight = 21.sp)
    val terminal = code.copy(fontSize = 11.5.sp, lineHeight = 17.825.sp)
}

object OrionShapes {
    val pane = RoundedCornerShape(22.dp)
    val sheet = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val card = RoundedCornerShape(16.dp)
    val shelf = RoundedCornerShape(16.dp)
    val pill = RoundedCornerShape(50)
    val projectTile = RoundedCornerShape(7.dp)
    val miniProjectTile = RoundedCornerShape(4.dp)
    val homeProject = RoundedCornerShape(17.dp)
    val dockIcon = RoundedCornerShape(15.dp)
}

private val shellScheme = with(OrionColors) {
    darkColorScheme(
        primary = accent, onPrimary = label,
        primaryContainer = accentTint, onPrimaryContainer = accentText,
        secondary = secondaryLabel, onSecondary = bg,
        secondaryContainer = surface3, onSecondaryContainer = label,
        tertiary = agentChangeText, onTertiary = bg,
        tertiaryContainer = surface2, onTertiaryContainer = agentChangeText,
        background = bg, onBackground = label,
        surface = surface1, onSurface = label, surfaceVariant = surface2, onSurfaceVariant = secondaryLabel,
        surfaceTint = Color.Transparent, surfaceDim = bg, surfaceBright = surface3,
        surfaceContainerLowest = bg, surfaceContainerLow = surface1, surfaceContainer = surface2,
        surfaceContainerHigh = surface3, surfaceContainerHighest = surface4,
        outline = interrupted, outlineVariant = separator,
        error = failedText, onError = bg, errorContainer = diffRemoved, onErrorContainer = failedText,
    )
}

private val shellTypography = with(OrionType) {
    Typography(
        displayLarge = largeTitle.copy(fontSize = 32.sp), displayMedium = largeTitle, displaySmall = largeTitle,
        headlineLarge = largeTitle, headlineMedium = sheetTitle, headlineSmall = sheetTitle.copy(fontSize = 20.sp),
        titleLarge = sheetTitle, titleMedium = rowTitle.copy(fontSize = 16.sp), titleSmall = rowTitle,
        bodyLarge = body.copy(fontSize = 15.sp), bodyMedium = body, bodySmall = secondary,
        labelLarge = rowTitle, labelMedium = body.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
        labelSmall = secondary.copy(fontSize = 12.sp),
    )
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun OrionTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = shellScheme, typography = shellTypography) {
        // No Material ripples anywhere: presses use the iOS-style highlight.
        CompositionLocalProvider(LocalContentColor provides OrionColors.label,
            androidx.compose.foundation.LocalIndication provides PressHighlight,
            androidx.compose.material3.LocalRippleConfiguration provides null) {
            ProvideTextStyle(OrionType.body, content)
        }
    }
}
