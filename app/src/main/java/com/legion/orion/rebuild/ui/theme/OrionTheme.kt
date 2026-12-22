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

/**
 * Basalt: flat, neutral graphite surfaces with two star colours.
 * Rigel (pale blue) marks actions and selection. Betelgeuse (orange) only ever means "needs you".
 */
object OrionColors {
    val bg = Color(0xFF0E0F12)
    val deskBg = Color(0xFF0B0C0E)
    val surface1 = Color(0xFF17191D)
    val surface2 = Color(0xFF1F2227)
    val surface3 = Color(0xFF2A2E35)
    val surface4 = Color(0xFF454C58)
    val glassSolid = surface1
    val glass = surface1
    val glassBorder = Color(0xFF2A2E35)
    val glassHighlight = Color(0xFF2A2E35)
    val separator = Color(0xFF2A2E35)
    val separatorVibrant = Color(0xFF262A30)
    val segmentTrack = surface2
    val segmentSelected = Color(0xFF3A414C)
    val progressTrack = surface3
    val label = Color(0xFFECEEF2)
    val secondaryLabel = Color(0xFFA0A8B5)

    /** Filled actions. Always pair with [onAccent] ink. */
    val accentFill = Color(0xFFA9C8FF)
    val onAccent = Color(0xFF0B1A33)
    /** Rings, progress indicators, active tracks and selection borders. */
    val accent = Color(0xFF8DB4FF)
    /** Links and interactive text on dark cards. */
    val accentText = Color(0xFFB4CFFF)
    val accentTint = Color(0xFF253049)
    val running = accent
    val needsYou = Color(0xFFFF8A5B)
    val needsYouText = Color(0xFFFFA582)
    val onNeedsYou = Color(0xFF331204)
    val finished = Color(0xFF5FD39A)
    val failed = Color(0xFFFF5C6C)
    val failedText = Color(0xFFFF8E99)
    val interrupted = Color(0xFF8B93A1)
    val agentChange = Color(0xFF8F8CFF)
    val agentChangeText = Color(0xFFB5B3FF)

    /** Space colours. None is close to the action, attention or failure colours. */
    val projectColors = listOf(
        Color(0xFFF2C14E), Color(0xFF6FD6A8), Color(0xFFB99CFF), Color(0xFF6CCFE6),
        Color(0xFFF29BCB), Color(0xFFB7D66B), Color(0xFFD9B38C),
    )

    val keyword = Color(0xFFFF7AB2)
    val string = Color(0xFFF0A07A)
    val function = Color(0xFF7CC9B5)
    val type = Color(0xFF7FD6F2)
    val decorator = Color(0xFFD9C777)
    val comment = Color(0xFF7F8896)
    val diffAdded = finished.copy(alpha = 0.14f)
    val diffRemoved = failed.copy(alpha = 0.14f)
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
    val largeTitle = body.copy(fontSize = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.025).em)
    val sheetTitle = body.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.02).em)
    val rowTitle = body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    val secondary = body.copy(fontSize = 13.sp, color = OrionColors.secondaryLabel)
    val section = secondary.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.em)
    // No ligatures: code has to show the characters that are really there.
    val code = body.copy(fontFamily = jetBrainsMono, fontSize = 12.5.sp, lineHeight = 21.sp, fontFeatureSettings = "\"calt\" 0, \"liga\" 0")
    val terminal = code.copy(fontSize = 11.5.sp, lineHeight = 17.825.sp)
}

object OrionShapes {
    val pane = RoundedCornerShape(18.dp)
    val sheet = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    val menu = RoundedCornerShape(14.dp)
    val alert = RoundedCornerShape(20.dp)
    val card = RoundedCornerShape(14.dp)
    val control = RoundedCornerShape(10.dp)
    val shelf = RoundedCornerShape(16.dp)
    val pill = RoundedCornerShape(50)
    val projectTile = RoundedCornerShape(7.dp)
    val miniProjectTile = RoundedCornerShape(4.dp)
    val homeProject = RoundedCornerShape(17.dp)
    val dockIcon = RoundedCornerShape(15.dp)
}

private val shellScheme = with(OrionColors) {
    darkColorScheme(
        primary = accent, onPrimary = onAccent,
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
