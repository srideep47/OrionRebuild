package com.legion.orion.rebuild.gallery

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.ui.theme.*

class DesignGalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { OrionTheme { DesignGallery(onDone = ::finish) } }
    }
}

@Composable
private fun DesignGallery(onDone: () -> Unit) {
    val pages = listOf("Foundations", "Controls", "Overlays", "Icons")
    var page by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().background(OrionColors.bg)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Design gallery", style = OrionType.largeTitle)
            PillButton("Done", onDone)
        }
        Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            SegmentedControl(pages, page, { page = it })
        }
        key(page) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)
                .padding(horizontal = if (page == 2) 0.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (page) {
                    0 -> Foundations()
                    1 -> Controls()
                    2 -> OverlayGallery()
                    3 -> IconsGallery()
                }
            }
        }
    }
}

@Composable
private fun Foundations() {
    SectionHeader("Job states")
    ListCard {
        OrionJobState.entries.forEachIndexed { index, state ->
            OrionRow(state.label, divider = index < OrionJobState.entries.lastIndex,
                leading = { StatusGlyph(state, size = 14.dp) },
                trailing = { StatusGlyph(state, size = 18.dp) })
        }
    }
    SectionHeader("Project colors")
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OrionColors.projectColors.forEachIndexed { i, color -> ProjectTile(('A' + i).toString(), color) }
    }
    SectionHeader("Project tile sizes")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        TileSize.entries.forEach { size -> ProjectTile("P", OrionColors.projectColors.first(), size = size) }
    }
    SectionHeader("Agent monograms")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 3.dp),
        horizontalArrangement = Arrangement.SpaceEvenly) {
        listOf("CC", "CX", "AG", "GB", "O").forEach { symbol ->
            val badge = when (symbol) {
                "O" -> null
                "AG" -> OrionColors.accent
                else -> OrionColors.finished
            }
            ProjectTile(symbol, if (symbol == "O") OrionColors.accent else OrionColors.surface2,
                size = TileSize.Launcher, textColor = OrionColors.label, badge = badge,
                badgeDescription = if (symbol == "AG") "Update ready" else "Signed in")
        }
    }
    SectionHeader("Typography")
    Column(Modifier.fillMaxWidth().background(OrionColors.surface1, OrionShapes.card).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(
            "Large title" to OrionType.largeTitle, "Sheet title" to OrionType.sheetTitle,
            "Window title" to OrionType.rowTitle, "Body" to OrionType.body,
            "Secondary label" to OrionType.secondary, "SECTION HEADER" to OrionType.section,
            "git status --short" to OrionType.code, "$ git diff" to OrionType.terminal,
        ).forEach { (label, style) -> Text(label, style = style) }
    }
    SectionHeader("Surface colors")
    ColorSamples(listOf("Background" to OrionColors.bg, "Desk" to OrionColors.deskBg,
        "Surface 1" to OrionColors.surface1, "Surface 2" to OrionColors.surface2,
        "Surface 3" to OrionColors.surface3, "Surface 4" to OrionColors.surface4,
        "Selected segment" to OrionColors.segmentSelected, "Glass" to OrionColors.glass,
        "Separator" to OrionColors.separator))
    SectionHeader("Text and syntax colors")
    ColorSamples(listOf("Label" to OrionColors.label, "Secondary" to OrionColors.secondaryLabel,
        "Accent" to OrionColors.accent, "Accent text" to OrionColors.accentText, "Accent tint" to OrionColors.accentTint,
        "Needs you text" to OrionColors.needsYouText, "Failed text" to OrionColors.failedText,
        "Agent change" to OrionColors.agentChange, "Agent text" to OrionColors.agentChangeText,
        "Keyword" to OrionColors.keyword, "String" to OrionColors.string, "Function" to OrionColors.function,
        "Type" to OrionColors.type, "Decorator" to OrionColors.decorator, "Comment" to OrionColors.comment,
        "Diff added" to OrionColors.diffAdded, "Diff removed" to OrionColors.diffRemoved))
}

@Composable
private fun ColorSamples(colors: List<Pair<String, Color>>) {
    colors.chunked(3).forEach { group ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            group.forEach { (name, color) ->
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Spacer(Modifier.fillMaxWidth().height(22.dp).background(color, RoundedCornerShape(6.dp)))
                    Text(name, style = OrionType.secondary)
                }
            }
            repeat(3 - group.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Controls() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var last by rememberSaveable { mutableStateOf("") }
    SectionHeader("Segmented control")
    SegmentedControl(listOf("Attention", "Running", "Finished"), tab, { tab = it })
    SectionHeader("Pill buttons")
    val buttons = listOf("Allow once" to PillStyle.Primary, "Re-run" to PillStyle.Neutral,
        "Return" to PillStyle.Tinted, "Stop" to PillStyle.Destructive, "Reply…" to PillStyle.Plain,
        "Merge" to PillStyle.Success, "Resolve" to PillStyle.Attention)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        buttons.chunked(2).forEach { pair ->
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (label, style) ->
                    PillButton(label, { last = label }, style = style)
                    PillButton(label, {}, style = style, enabled = false)
                }
            }
        }
    }
    SectionHeader("List rows")
    ListCard {
        OrionRow("Display and desk", value = "Desk layout", divider = true, onClick = { last = "Display and desk" },
            leading = {
                Box(Modifier.size(29.dp).background(Color(0xFF30B0C7), RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) {
                    Icon(OrionIcons.DisplaySettings, null, Modifier.size(16.dp), tint = OrionColors.label)
                }
            }, trailing = { Text("›", color = Color(0xFFEBEBF5).copy(alpha = .4f), style = OrionType.body.copy(fontSize = 15.sp)) })
        OrionRow("Typography", value = "Inter", divider = true, onClick = { last = "Typography" })
        OrionRow("Linux workspace", leading = { ProjectTile("U", OrionColors.surface3, textColor = OrionColors.label) })
    }
    SectionHeader("Glass surface")
    val backdrop = rememberGlassBackdrop()
    Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.matchParentSize().glassBackdrop(backdrop)) {
            OrionColors.projectColors.forEach { color -> Spacer(Modifier.weight(1f).fillMaxHeight().background(color)) }
        }
        GlassSurface(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(48.dp), backdrop = backdrop) {
            Text("Window shelf", Modifier.align(Alignment.Center), style = OrionType.rowTitle)
        }
    }
    if (last.isNotEmpty()) Text("Selected · $last", style = OrionType.secondary)
    SectionHeader("Solid glass")
    GlassSurface(Modifier.fillMaxWidth().height(48.dp)) {
        Text("Window shelf", Modifier.align(Alignment.Center), style = OrionType.rowTitle)
    }
    SectionHeader("Open it")
    var placement by rememberSaveable { mutableIntStateOf(1) }
    SegmentedControl(listOf("Full screen", "Beside Preview", "In background"), placement,
        { placement = it }, segmentHeight = 32.dp)
    SectionHeader("Git")
    var gitTab by rememberSaveable { mutableIntStateOf(0) }
    SegmentedControl(listOf("Changes", "History", "Branches"), gitTab, { gitTab = it },
        trackColor = OrionColors.surface1, selectedColor = OrionColors.surface3)
}

@Composable
private fun IconsGallery() {
    SectionHeader("Shell icons")
    OrionIcons.catalog.entries.chunked(3).forEach { group ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            group.forEach { (name, vector) ->
                Column(Modifier.weight(1f).background(OrionColors.surface1, OrionShapes.card).padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(vector, contentDescription = null, modifier = Modifier.size(24.dp), tint = Color.Unspecified)
                    Text(name, style = OrionType.secondary.copy(fontSize = 12.sp))
                }
            }
            repeat(3 - group.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}
