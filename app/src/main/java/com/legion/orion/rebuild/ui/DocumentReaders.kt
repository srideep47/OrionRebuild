package com.legion.orion.rebuild.ui

import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node

enum class PreviewFormat(val label: String) {
    Text("Text"),
    Markdown("Markdown"),
    CsvTable("Table"),
    Spreadsheet("Spreadsheet"),
    Document("Document"),
    Presentation("Presentation"),
    Pdf("PDF"),
    Image("Image"),
    Svg("SVG"),
    Html("HTML"),
    Media("Media"),
    Apk("Android APK"),
    Binary("File"),
}

internal data class SpreadsheetSheet(val name: String, val rows: List<List<String>>)

internal sealed interface DocBlock {
    data class Heading(val level: Int, val text: String) : DocBlock
    data class Paragraph(val text: String) : DocBlock
    data class Bullet(val text: String) : DocBlock
    data class Table(val rows: List<List<String>>) : DocBlock
}

internal data class SlidePage(val number: Int, val title: String, val lines: List<String>)

fun classifyFileFormat(path: String): PreviewFormat {
    val ext = path.substringAfterLast('/', path).substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when (ext) {
        "md", "markdown", "mdx" -> PreviewFormat.Markdown
        "csv", "tsv" -> PreviewFormat.CsvTable
        "xlsx", "xlsm" -> PreviewFormat.Spreadsheet
        "docx" -> PreviewFormat.Document
        "pptx" -> PreviewFormat.Presentation
        "pdf" -> PreviewFormat.Pdf
        "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic" -> PreviewFormat.Image
        "svg" -> PreviewFormat.Svg
        "html", "htm" -> PreviewFormat.Html
        "mp3", "wav", "m4a", "ogg", "opus", "flac", "mp4", "webm", "mov", "m4v" -> PreviewFormat.Media
        "apk" -> PreviewFormat.Apk
        "xls", "doc", "ppt", "zip", "tar", "gz", "xz", "7z", "jar", "so", "bin", "wasm", "db", "sqlite" -> PreviewFormat.Binary
        else -> PreviewFormat.Text
    }
}

internal fun isRichPreviewFormat(format: PreviewFormat): Boolean =
    format in setOf(
        PreviewFormat.Markdown,
        PreviewFormat.CsvTable,
        PreviewFormat.Spreadsheet,
        PreviewFormat.Document,
        PreviewFormat.Presentation,
        PreviewFormat.Pdf,
        PreviewFormat.Image,
        PreviewFormat.Svg,
        PreviewFormat.Html,
    )

internal fun isTextBackedFormat(format: PreviewFormat): Boolean =
    format in setOf(PreviewFormat.Text, PreviewFormat.Markdown, PreviewFormat.CsvTable, PreviewFormat.Svg, PreviewFormat.Html)

internal fun mimeTypeFor(path: String): String {
    val ext = path.substringAfterLast('/', path).substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when (ext) {
        "md", "markdown" -> "text/markdown"
        "csv" -> "text/csv"
        "tsv" -> "text/tab-separated-values"
        "json" -> "application/json"
        "html", "htm" -> "text/html"
        "svg" -> "image/svg+xml"
        "pdf" -> "application/pdf"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "xlsm" -> "application/vnd.ms-excel.sheet.macroEnabled.12"
        "xls" -> "application/vnd.ms-excel"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "doc" -> "application/msword"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "ppt" -> "application/vnd.ms-powerpoint"
        "apk" -> "application/vnd.android.package-archive"
        "zip" -> "application/zip"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}

internal fun formatByteSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

internal fun openFileWithAndroidApp(context: Context, file: File): String? = runCatching {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mimeTypeFor(file.name))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(Intent.createChooser(intent, "Open ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    null
}.getOrElse { error -> error.message ?: "No Android app available to open ${file.name}." }

internal fun shareFileFromOrion(context: Context, file: File): String? = runCatching {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeTypeFor(file.name)
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share ${file.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    null
}.getOrElse { error -> error.message ?: "Could not share ${file.name}." }

/** Parses RFC-4180 CSV or TSV text into rows capped cleanly for responsive previewing. */
internal fun parseDelimitedTable(
    text: String,
    delimiter: Char = ',',
    maxRows: Int = 500,
    maxCols: Int = 60,
): SpreadsheetSheet {
    val rows = ArrayList<List<String>>()
    val row = ArrayList<String>()
    val cell = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < text.length && rows.size < maxRows) {
        val ch = text[i]
        when {
            inQuotes -> {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else inQuotes = false
                } else cell.append(ch)
            }
            ch == '"' -> inQuotes = true
            ch == delimiter -> {
                if (row.size < maxCols) row.add(cell.toString())
                cell.setLength(0)
            }
            ch == '\r' -> Unit
            ch == '\n' -> {
                if (row.size < maxCols) row.add(cell.toString())
                cell.setLength(0)
                if (row.any { it.isNotEmpty() } || rows.isNotEmpty()) rows.add(row.toList())
                row.clear()
            }
            else -> cell.append(ch)
        }
        i++
    }
    if ((cell.isNotEmpty() || row.isNotEmpty()) && rows.size < maxRows) {
        if (row.size < maxCols) row.add(cell.toString())
        rows.add(row.toList())
    }
    val width = rows.maxOfOrNull { it.size } ?: 0
    val normalized = rows.map { r -> if (r.size < width) r + List(width - r.size) { "" } else r }
    return SpreadsheetSheet(if (delimiter == '\t') "TSV" else "CSV", normalized)
}

internal fun parseXlsxSheets(file: File, maxRowsPerSheet: Int = 400, maxCols: Int = 50): List<SpreadsheetSheet> {
    val entries = readZipXmlEntries(file) { name ->
        name == "xl/workbook.xml" ||
            name == "xl/_rels/workbook.xml.rels" ||
            name == "xl/sharedStrings.xml" ||
            (name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml"))
    }
    val sharedStrings = entries["xl/sharedStrings.xml"]?.let(::parseSharedStrings).orEmpty()
    val rels = entries["xl/_rels/workbook.xml.rels"]?.let(::parseWorkbookRels).orEmpty()
    val workbookDoc = entries["xl/workbook.xml"]?.let(::parseXml)

    val targets = mutableListOf<Pair<String, String>>()
    if (workbookDoc != null) {
        val sheets = workbookDoc.getElementsByTagNameNS("*", "sheet")
        for (i in 0 until sheets.length) {
            val el = sheets.item(i) as? Element ?: continue
            val name = el.getAttribute("name").ifBlank { "Sheet ${i + 1}" }
            val rId = el.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id")
                .ifBlank { el.getAttribute("r:id") }
            val target = rels[rId]?.let { raw ->
                val clean = raw.removePrefix("/")
                if (clean.startsWith("xl/")) clean else "xl/$clean"
            } ?: "xl/worksheets/sheet${i + 1}.xml"
            targets += name to target
        }
    }
    if (targets.isEmpty()) {
        entries.keys.filter { it.startsWith("xl/worksheets/sheet") }.sorted()
            .forEachIndexed { idx, path -> targets += "Sheet ${idx + 1}" to path }
    }

    return targets.mapNotNull { (title, path) ->
        val bytes = entries[path] ?: return@mapNotNull null
        val rows = parseWorksheetRows(bytes, sharedStrings, maxRowsPerSheet, maxCols)
        SpreadsheetSheet(title, rows)
    }
}

internal fun parseDocxBlocks(file: File, maxBlocks: Int = 600): List<DocBlock> {
    val entries = readZipXmlEntries(file) { it == "word/document.xml" }
    val bytes = entries["word/document.xml"] ?: return emptyList()
    val doc = parseXml(bytes)
    val bodies = doc.getElementsByTagNameNS("*", "body")
    val body = (bodies.item(0) as? Element) ?: return emptyList()
    val out = ArrayList<DocBlock>()
    val children = body.childNodes
    for (i in 0 until children.length) {
        if (out.size >= maxBlocks) break
        val node = children.item(i) as? Element ?: continue
        when (node.localName) {
            "p" -> parseDocxParagraph(node)?.let(out::add)
            "tbl" -> parseDocxTable(node)?.let(out::add)
        }
    }
    return out
}

internal fun parsePptxSlides(file: File, maxSlides: Int = 120): List<SlidePage> {
    val slideNameRegex = Regex("ppt/slides/slide(\\d+)\\.xml")
    val entries = readZipXmlEntries(file) { slideNameRegex.matches(it) }
    return entries.entries
        .mapNotNull { (name, bytes) ->
            val num = slideNameRegex.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
            num to bytes
        }
        .sortedBy { it.first }
        .take(maxSlides)
        .map { (number, bytes) ->
            val doc = parseXml(bytes)
            val paragraphs = ArrayList<String>()
            val pNodes = doc.getElementsByTagNameNS("*", "p")
            for (i in 0 until pNodes.length) {
                val pEl = pNodes.item(i) as? Element ?: continue
                val txt = collectElementsText(pEl, "t").trim()
                if (txt.isNotEmpty() && paragraphs.lastOrNull() != txt) paragraphs.add(txt)
            }
            val title = paragraphs.firstOrNull().orEmpty().ifBlank { "Slide $number" }
            val bodyLines = if (paragraphs.size > 1) paragraphs.drop(1) else emptyList()
            SlidePage(number, title, bodyLines)
        }
}

private fun parseSharedStrings(bytes: ByteArray): List<String> {
    val doc = parseXml(bytes)
    val list = doc.getElementsByTagNameNS("*", "si")
    return (0 until list.length).map { i ->
        val si = list.item(i) as? Element ?: return@map ""
        collectElementsText(si, "t")
    }
}

private fun parseWorkbookRels(bytes: ByteArray): Map<String, String> {
    val doc = parseXml(bytes)
    val nodes = doc.getElementsByTagNameNS("*", "Relationship")
    val map = LinkedHashMap<String, String>()
    for (i in 0 until nodes.length) {
        val el = nodes.item(i) as? Element ?: continue
        val id = el.getAttribute("Id")
        val target = el.getAttribute("Target")
        if (id.isNotBlank() && target.isNotBlank()) map[id] = target
    }
    return map
}

private fun parseWorksheetRows(
    bytes: ByteArray,
    shared: List<String>,
    maxRows: Int,
    maxCols: Int,
): List<List<String>> {
    val doc = parseXml(bytes)
    val rowNodes = doc.getElementsByTagNameNS("*", "row")
    val tableRows = ArrayList<List<String>>()
    var width = 0
    for (i in 0 until minOf(rowNodes.length, maxRows)) {
        val rowEl = rowNodes.item(i) as? Element ?: continue
        val cells = rowEl.getElementsByTagNameNS("*", "c")
        val values = linkedMapOf<Int, String>()
        var nextAutoCol = 0
        for (j in 0 until cells.length) {
            val cellEl = cells.item(j) as? Element ?: continue
            val col = cellRefToColIndex(cellEl.getAttribute("r")) ?: nextAutoCol
            nextAutoCol = col + 1
            if (col >= maxCols) continue
            val type = cellEl.getAttribute("t")
            val vText = firstChildText(cellEl, "v")
            val text = when (type) {
                "s" -> vText?.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                "inlineStr" -> firstChildElement(cellEl, "is")?.let { collectElementsText(it, "t") }.orEmpty()
                "b" -> if (vText == "1") "TRUE" else if (vText == "0") "FALSE" else vText.orEmpty()
                else -> vText ?: collectElementsText(cellEl, "t")
            }
            if (text.isNotEmpty()) {
                values[col] = text
                width = maxOf(width, col + 1)
            }
        }
        if (values.isNotEmpty() || tableRows.isNotEmpty()) {
            val rowWidth = maxOf(width, (values.keys.maxOrNull() ?: -1) + 1)
            tableRows.add(List(rowWidth) { idx -> values[idx].orEmpty() })
        }
    }
    return tableRows.map { r -> if (r.size < width) r + List(width - r.size) { "" } else r }
}

private fun parseDocxParagraph(p: Element): DocBlock? {
    val pPr = firstChildElement(p, "pPr")
    val style = pPr?.let { firstChildElement(it, "pStyle") }?.getAttribute("w:val")
        ?: pPr?.let { firstChildElement(it, "pStyle") }?.getAttribute("val")
        ?: ""
    val isBullet = pPr?.let { firstChildElement(it, "numPr") } != null
    val text = collectDocxRunText(p).trim()
    if (text.isEmpty()) return null
    val headingMatch = Regex("Heading(\\d+)", RegexOption.IGNORE_CASE).find(style)
    return when {
        headingMatch != null -> DocBlock.Heading(headingMatch.groupValues[1].toIntOrNull()?.coerceIn(1, 3) ?: 2, text)
        style.equals("Title", ignoreCase = true) -> DocBlock.Heading(1, text)
        isBullet -> DocBlock.Bullet(text)
        else -> DocBlock.Paragraph(text)
    }
}

private fun parseDocxTable(tbl: Element): DocBlock.Table? {
    val rows = ArrayList<List<String>>()
    val rowNodes = tbl.childNodes
    for (i in 0 until rowNodes.length) {
        val tr = rowNodes.item(i) as? Element ?: continue
        if (tr.localName != "tr") continue
        val rowCells = ArrayList<String>()
        val trChildren = tr.childNodes
        for (j in 0 until trChildren.length) {
            val tc = trChildren.item(j) as? Element ?: continue
            if (tc.localName != "tc") continue
            val paragraphs = tc.getElementsByTagNameNS("*", "p")
            val cellText = (0 until paragraphs.length)
                .mapNotNull { idx -> (paragraphs.item(idx) as? Element)?.let(::collectDocxRunText)?.trim()?.takeIf(String::isNotEmpty) }
                .joinToString("\n")
            rowCells.add(cellText)
        }
        if (rowCells.isNotEmpty()) rows.add(rowCells)
    }
    return rows.takeIf { it.isNotEmpty() }?.let { DocBlock.Table(it) }
}

private fun collectDocxRunText(node: Element): String {
    val sb = StringBuilder()
    fun walk(n: Node) {
        if (n is Element) {
            when (n.localName) {
                "t", "delText" -> sb.append(n.textContent.orEmpty())
                "tab" -> sb.append('\t')
                "br", "cr" -> sb.append('\n')
                else -> {
                    val children = n.childNodes
                    for (i in 0 until children.length) walk(children.item(i))
                }
            }
        }
    }
    walk(node)
    return sb.toString()
}

private fun cellRefToColIndex(ref: String): Int? {
    if (ref.isBlank()) return null
    var col = 0
    var seen = false
    for (ch in ref) {
        if (ch in 'A'..'Z') {
            col = col * 26 + (ch - 'A' + 1)
            seen = true
        } else if (ch in 'a'..'z') {
            col = col * 26 + (ch - 'a' + 1)
            seen = true
        } else break
    }
    return if (seen && col > 0) col - 1 else null
}

private fun firstChildElement(parent: Element, localName: String): Element? {
    val children = parent.childNodes
    for (i in 0 until children.length) {
        val el = children.item(i) as? Element ?: continue
        if (el.localName == localName) return el
    }
    return null
}

private fun firstChildText(parent: Element, localName: String): String? =
    firstChildElement(parent, localName)?.textContent

private fun collectElementsText(root: Element, localName: String): String {
    val nodes = root.getElementsByTagNameNS("*", localName)
    if (nodes.length == 0) return ""
    val sb = StringBuilder()
    for (i in 0 until nodes.length) sb.append(nodes.item(i).textContent.orEmpty())
    return sb.toString()
}

private fun parseXml(bytes: ByteArray): Document {
    val factory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    }
    return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
}

private fun readZipXmlEntries(file: File, keep: (String) -> Boolean): Map<String, ByteArray> {
    val out = LinkedHashMap<String, ByteArray>()
    var totalRead = 0L
    var count = 0
    ZipInputStream(file.inputStream().buffered()).use { zip ->
        while (count < 240 && totalRead < 10L * 1024L * 1024L) {
            val entry = zip.nextEntry ?: break
            count++
            if (!entry.isDirectory && keep(entry.name)) {
                val buf = ByteArray(16 * 1024)
                val baos = ByteArrayOutputStream()
                while (totalRead < 10L * 1024L * 1024L) {
                    val read = zip.read(buf)
                    if (read <= 0) break
                    totalRead += read
                    baos.write(buf, 0, read)
                }
                out[entry.name] = baos.toByteArray()
            }
        }
    }
    return out
}
