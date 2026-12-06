package com.legion.orion.rebuild.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.legion.orion.rebuild.ui.theme.OrionColors
import com.legion.orion.rebuild.ui.theme.OrionIcons
import com.legion.orion.rebuild.ui.theme.OrionType
import com.legion.orion.rebuild.ui.theme.PillButton
import com.legion.orion.rebuild.ui.theme.PillStyle
import com.legion.orion.rebuild.ui.theme.OrionField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun MarkdownDocumentViewer(
    text: String,
    onCopyCode: (String) -> Unit,
    onOpenTarget: (String) -> Unit,
    resolveImageFile: ((String) -> File?)? = null,
) {
    Column(
        Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp))
            .background(OrionColors.bg)
            .border(.5.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(14.dp))
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        RichMarkdownBlock(
            text = text,
            onCopyCode = onCopyCode,
            onOpenTarget = onOpenTarget,
            resolveImageFile = resolveImageFile,
            selectable = true,
        )
    }
}

@Composable
internal fun SpreadsheetDocumentViewer(
    sheets: List<SpreadsheetSheet>,
    emptyMessage: String = "No cells found in this spreadsheet.",
) {
    var activeTab by remember(sheets) { mutableIntStateOf(0) }
    var filter by remember(sheets) { mutableStateOf("") }
    if (sheets.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
            Text(emptyMessage, style = OrionType.secondary)
        }
        return
    }
    val sheet = sheets[activeTab.coerceIn(sheets.indices)]
    val filteredRows = remember(sheet, filter) {
        val term = filter.trim()
        if (term.isEmpty()) sheet.rows
        else sheet.rows.filterIndexed { idx, row -> idx == 0 || row.any { it.contains(term, ignoreCase = true) } }
    }
    val colCount = remember(sheet) { (sheet.rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1) }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (sheets.size > 1) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                sheets.forEachIndexed { idx, s ->
                    ToolChip(s.name, { activeTab = idx }, selected = idx == activeTab)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OrionField(filter, { filter = it }, "Filter rows in ${sheet.name}…", Modifier.weight(1f), fill = OrionColors.surface2)
            Text("${sheet.rows.size} rows · $colCount cols", style = OrionType.secondary.copy(fontSize = 11.5.sp))
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(OrionColors.surface1)
                .border(.5.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(12.dp))
                .horizontalScroll(rememberScrollState()),
        ) {
            LazyColumn(Modifier.fillMaxHeight()) {
                itemsIndexed(filteredRows) { rIdx, row ->
                    val isHeader = rIdx == 0 && filteredRows.size > 1
                    Row(
                        Modifier.background(
                            when {
                                isHeader -> OrionColors.surface2
                                rIdx % 2 == 1 -> OrionColors.surface2.copy(alpha = .24f)
                                else -> Color.Transparent
                            }
                        )
                    ) {
                        Box(
                            Modifier.width(44.dp).padding(horizontal = 6.dp, vertical = 7.dp),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            Text(
                                "${rIdx + 1}",
                                style = OrionType.code.copy(fontSize = 11.sp, color = OrionColors.secondaryLabel),
                            )
                        }
                        for (c in 0 until colCount) {
                            val cell = row.getOrElse(c) { "" }
                            Box(Modifier.width(140.dp).padding(horizontal = 10.dp, vertical = 7.dp)) {
                                Text(
                                    cell,
                                    style = (if (isHeader) OrionType.rowTitle else OrionType.body).copy(fontSize = 12.5.sp),
                                    color = OrionColors.label,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    HorizontalDivider(thickness = .5.dp, color = OrionColors.separator)
                }
            }
        }
    }
}

@Composable
internal fun BinarySpreadsheetLoader(file: File, onOpenExternal: () -> Unit) {
    var sheets by remember(file.path, file.lastModified()) { mutableStateOf<List<SpreadsheetSheet>?>(null) }
    var error by remember(file.path, file.lastModified()) { mutableStateOf<String?>(null) }
    LaunchedEffect(file.path, file.lastModified()) {
        try {
            sheets = withContext(Dispatchers.IO) { parseXlsxSheets(file) }
            error = null
        } catch (e: Exception) {
            error = e.message ?: "Could not parse spreadsheet."
        }
    }
    when {
        error != null -> BinaryParseErrorBox(file, error!!, onOpenExternal)
        sheets == null -> ViewerLoadingBox("Loading ${file.name}…")
        else -> SpreadsheetDocumentViewer(sheets!!, "This workbook has no readable cells. Try opening externally.")
    }
}

@Composable
internal fun BinaryDocxLoader(file: File, onOpenExternal: () -> Unit) {
    var blocks by remember(file.path, file.lastModified()) { mutableStateOf<List<DocBlock>?>(null) }
    var error by remember(file.path, file.lastModified()) { mutableStateOf<String?>(null) }
    LaunchedEffect(file.path, file.lastModified()) {
        try {
            blocks = withContext(Dispatchers.IO) { parseDocxBlocks(file) }
            error = null
        } catch (e: Exception) {
            error = e.message ?: "Could not read Word document."
        }
    }
    when {
        error != null -> BinaryParseErrorBox(file, error!!, onOpenExternal)
        blocks == null -> ViewerLoadingBox("Reading ${file.name}…")
        blocks!!.isEmpty() -> BinaryParseErrorBox(file, "No readable paragraphs in this document.", onOpenExternal)
        else -> Column(
            Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp))
                .background(OrionColors.bg)
                .border(.5.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(14.dp))
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            blocks!!.forEach { block ->
                when (block) {
                    is DocBlock.Heading -> Text(
                        block.text,
                        style = when (block.level) {
                            1 -> OrionType.sheetTitle.copy(fontSize = 20.sp)
                            2 -> OrionType.section.copy(fontSize = 17.sp)
                            else -> OrionType.rowTitle.copy(fontSize = 15.5.sp)
                        },
                        color = OrionColors.label,
                    )
                    is DocBlock.Paragraph -> Text(block.text, style = OrionType.body.copy(fontSize = 15.sp, lineHeight = 23.sp), color = OrionColors.label)
                    is DocBlock.Bullet -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("•", color = OrionColors.secondaryLabel)
                        Text(block.text, Modifier.weight(1f), style = OrionType.body.copy(fontSize = 15.sp, lineHeight = 22.sp), color = OrionColors.label)
                    }
                    is DocBlock.Table -> {
                        val cols = (block.rows.maxOfOrNull { it.size } ?: 1).coerceAtLeast(1)
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(OrionColors.surface1)
                            .border(.5.dp, Color.White.copy(alpha = .10f), RoundedCornerShape(10.dp))
                            .horizontalScroll(rememberScrollState())) {
                            Column {
                                block.rows.forEachIndexed { rIdx, r ->
                                    if (rIdx > 0) HorizontalDivider(thickness = .5.dp, color = OrionColors.separator)
                                    Row(Modifier.background(if (rIdx == 0) OrionColors.surface2 else Color.Transparent)) {
                                        for (c in 0 until cols) {
                                            Box(Modifier.widthIn(min = 96.dp, max = 220.dp).padding(8.dp)) {
                                                Text(r.getOrElse(c) { "" }, style = (if (rIdx == 0) OrionType.rowTitle else OrionType.body).copy(fontSize = 12.5.sp), color = OrionColors.label)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BinaryPptxLoader(file: File, onOpenExternal: () -> Unit) {
    var slides by remember(file.path, file.lastModified()) { mutableStateOf<List<SlidePage>?>(null) }
    var error by remember(file.path, file.lastModified()) { mutableStateOf<String?>(null) }
    LaunchedEffect(file.path, file.lastModified()) {
        try {
            slides = withContext(Dispatchers.IO) { parsePptxSlides(file) }
            error = null
        } catch (e: Exception) {
            error = e.message ?: "Could not read presentation."
        }
    }
    when {
        error != null -> BinaryParseErrorBox(file, error!!, onOpenExternal)
        slides == null -> ViewerLoadingBox("Loading ${file.name}…")
        slides!!.isEmpty() -> BinaryParseErrorBox(file, "No slide text found in this presentation.", onOpenExternal)
        else -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(slides!!) { _, slide ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(OrionColors.surface1)
                        .border(.5.dp, Color.White.copy(alpha = .10f), RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("SLIDE ${slide.number}", style = OrionType.section.copy(fontSize = 11.sp), color = OrionColors.accentText)
                    Text(slide.title, style = OrionType.sheetTitle.copy(fontSize = 18.sp), color = OrionColors.label)
                    slide.lines.forEach { line ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("•", color = OrionColors.secondaryLabel)
                            Text(line, Modifier.weight(1f), style = OrionType.body.copy(fontSize = 14.5.sp, lineHeight = 21.sp), color = OrionColors.label)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PdfDocumentViewer(file: File, onOpenExternal: () -> Unit) {
    var pageCount by remember(file.path, file.lastModified()) { mutableIntStateOf(0) }
    var pageIndex by remember(file.path, file.lastModified()) { mutableIntStateOf(0) }
    var zoom by remember(file.path) { mutableFloatStateOf(1f) }
    var bitmap by remember(file.path, file.lastModified(), pageIndex, zoom) { mutableStateOf<Bitmap?>(null) }
    var error by remember(file.path, file.lastModified()) { mutableStateOf<String?>(null) }

    LaunchedEffect(file.path, file.lastModified(), pageIndex, zoom) {
        try {
            val rendered = withContext(Dispatchers.IO) {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        pageCount = renderer.pageCount
                        if (renderer.pageCount <= 0) return@withContext null
                        val safeIdx = pageIndex.coerceIn(0, renderer.pageCount - 1)
                        renderer.openPage(safeIdx).use { page ->
                            val scale = (2f * zoom).coerceIn(1.5f, 3.5f)
                            val w = (page.width * scale).toInt().coerceIn(320, 2200)
                            val h = (page.height * scale).toInt().coerceIn(320, 3200)
                            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                                Canvas(bmp).drawColor(android.graphics.Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                        }
                    }
                }
            }
            bitmap = rendered
            error = null
        } catch (e: Exception) {
            error = e.message ?: "Could not render PDF."
        }
    }

    if (error != null) {
        BinaryParseErrorBox(file, error!!, onOpenExternal)
        return
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(OrionColors.surface1).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PillButton("Prev", { if (pageIndex > 0) pageIndex-- }, enabled = pageIndex > 0)
            Text(
                if (pageCount > 0) "Page ${pageIndex + 1} / $pageCount" else "Loading…",
                Modifier.weight(1f),
                style = OrionType.rowTitle.copy(fontSize = 13.sp),
                color = OrionColors.label,
            )
            PillButton("Next", { if (pageIndex < pageCount - 1) pageIndex++ }, enabled = pageIndex < pageCount - 1)
            PillButton("${(zoom * 100).toInt()}%", { zoom = if (zoom >= 1.75f) 1f else zoom + 0.5f })
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF202127))
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState())
                .padding(10.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            val bmp = bitmap
            if (bmp == null) CircularProgressIndicator(Modifier.padding(24.dp), color = OrionColors.accentText)
            else Image(bmp.asImageBitmap(), "PDF page ${pageIndex + 1}", Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.FillWidth)
        }
    }
}

@Composable
internal fun ImageDocumentViewer(file: File) {
    var zoom by remember(file.path) { mutableFloatStateOf(1f) }
    val info = remember(file.path, file.lastModified()) {
        runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, opts)
            val fullW = opts.outWidth
            val fullH = opts.outHeight
            var sample = 1
            while (fullW / sample > 2048 || fullH / sample > 2048) sample *= 2
            val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            Triple(bmp, fullW, fullH)
        }.getOrNull()
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(OrionColors.surface1).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val dims = if (info != null && info.second > 0) "${info.second}×${info.third} · ${formatByteSize(file.length())}" else formatByteSize(file.length())
            Text(dims, Modifier.weight(1f), style = OrionType.secondary.copy(fontSize = 12.5.sp))
            PillButton(if (zoom == 1f) "Fit" else "${(zoom * 100).toInt()}%", { zoom = if (zoom >= 2f) 1f else zoom + .5f })
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF111216))
                .border(.5.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(14.dp))
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = info?.first
            if (bmp != null) {
                Image(
                    bmp.asImageBitmap(),
                    file.name,
                    Modifier.fillMaxWidth(zoom).padding(10.dp),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Text("Could not decode image.", style = OrionType.secondary)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun SvgOrHtmlPreviewView(file: File?, svgOrHtmlText: String?) {
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).background(Color.White)) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = true
                    settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
                    }
                }
            },
            update = { web ->
                if (file != null && svgOrHtmlText == null) {
                    web.loadUrl("file://${file.absolutePath}")
                } else {
                    val html = svgOrHtmlText ?: file?.takeIf { it.isFile }?.readText().orEmpty()
                    val base = file?.parentFile?.let { "file://${it.absolutePath}/" }
                    web.loadDataWithBaseURL(base, html, "text/html", "utf-8", null)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
internal fun BinaryFileSummaryView(
    file: File,
    format: PreviewFormat,
    onOpenAndroid: () -> Unit,
    onShare: () -> Unit,
    onInstallApk: (() -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val (badge, tint) = fileBadge(file.name)
        Box(
            Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)).background(tint.copy(alpha = .16f))
                .border(1.dp, tint.copy(alpha = .35f), RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(badge, style = OrionType.sheetTitle.copy(fontSize = 18.sp), color = tint)
        }
        Spacer(Modifier.height(14.dp))
        Text(file.name, style = OrionType.sheetTitle, color = OrionColors.label)
        Spacer(Modifier.height(6.dp))
        Text("${format.label} · ${formatByteSize(file.length())}", style = OrionType.secondary)
        Spacer(Modifier.height(4.dp))
        Text(file.absolutePath, style = OrionType.code.copy(fontSize = 11.5.sp, color = OrionColors.secondaryLabel), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (format == PreviewFormat.Apk && onInstallApk != null) {
                PillButton("Install APK", onInstallApk, style = PillStyle.Primary)
            } else {
                PillButton("Open with Android app", onOpenAndroid, style = PillStyle.Primary)
            }
            PillButton("Share", onShare, style = PillStyle.Neutral)
        }
    }
}

@Composable
private fun ViewerLoadingBox(label: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(22.dp), color = OrionColors.accentText, strokeWidth = 2.dp)
            Text(label, style = OrionType.secondary)
        }
    }
}

@Composable
private fun BinaryParseErrorBox(file: File, message: String, onOpenExternal: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, style = OrionType.body, color = OrionColors.secondaryLabel)
        Spacer(Modifier.height(12.dp))
        PillButton("Open with Android app", onOpenExternal, style = PillStyle.Primary)
    }
}
