package com.legion.orion.rebuild.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentReadersTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun classifiesAllCommonFormatsAndMimeTypes() {
        assertEquals(PreviewFormat.Markdown, classifyFileFormat("docs/report.MD"))
        assertEquals(PreviewFormat.CsvTable, classifyFileFormat("data/metrics.csv"))
        assertEquals(PreviewFormat.Spreadsheet, classifyFileFormat("out/budget.xlsx"))
        assertEquals(PreviewFormat.Document, classifyFileFormat("out/spec.docx"))
        assertEquals(PreviewFormat.Presentation, classifyFileFormat("deck/demo.pptx"))
        assertEquals(PreviewFormat.Pdf, classifyFileFormat("papers/guide.pdf"))
        assertEquals(PreviewFormat.Image, classifyFileFormat("assets/shot.png"))
        assertEquals(PreviewFormat.Svg, classifyFileFormat("icons/logo.svg"))
        assertEquals(PreviewFormat.Html, classifyFileFormat("dist/index.html"))
        assertEquals(PreviewFormat.Apk, classifyFileFormat("app-debug.apk"))
        assertEquals(PreviewFormat.Text, classifyFileFormat("notes/todo.txt"))
        assertEquals(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            mimeTypeFor("budget.xlsx"),
        )
    }

    @Test
    fun parsesQuotedCsvWithEscapedQuotesCleanly() {
        val sheet = parseDelimitedTable("Name,Notes,Amount\n\"Ada, Lovelace\",\"He said \"\"hello\"\"\",42\nBob,Plain")
        assertEquals(3, sheet.rows.size)
        assertEquals(listOf("Ada, Lovelace", "He said \"hello\"", "42"), sheet.rows[1])
        assertEquals(listOf("Bob", "Plain", ""), sheet.rows[2])
    }

    @Test
    fun parsesXlsxWorkbookSharedStringsAndSparseCells() {
        val xlsx = temp.newFile("sample.xlsx")
        writeZip(
            xlsx,
            mapOf(
                "xl/workbook.xml" to """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                              xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                      <sheets><sheet name="Summary" sheetId="1" r:id="rId1"/></sheets>
                    </workbook>
                """.trimIndent(),
                "xl/_rels/workbook.xml.rels" to """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                      <Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
                    </Relationships>
                """.trimIndent(),
                "xl/sharedStrings.xml" to """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <si><t>Metric</t></si>
                      <si><r><t>Total </t></r><r><t>Users</t></r></si>
                    </sst>
                """.trimIndent(),
                "xl/worksheets/sheet1.xml" to """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheetData>
                        <row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1" t="inlineStr"><is><t>Status</t></is></c></row>
                        <row r="2"><c r="A2" t="s"><v>1</v></c><c r="B2"><v>128</v></c><c r="C2" t="b"><v>1</v></c></row>
                      </sheetData>
                    </worksheet>
                """.trimIndent(),
            ),
        )
        val sheets = parseXlsxSheets(xlsx)
        assertEquals(1, sheets.size)
        assertEquals("Summary", sheets[0].name)
        assertEquals(listOf("Metric", "", "Status"), sheets[0].rows[0])
        assertEquals(listOf("Total Users", "128", "TRUE"), sheets[0].rows[1])
    }

    @Test
    fun parsesDocxParagraphsBulletsAndTables() {
        val docx = temp.newFile("spec.docx")
        writeZip(
            docx,
            mapOf(
                "word/document.xml" to """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                      <w:body>
                        <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Architecture</w:t></w:r></w:p>
                        <w:p><w:r><w:t>Clean overview.</w:t></w:r></w:p>
                        <w:p><w:pPr><w:numPr/></w:pPr><w:r><w:t>Item one</w:t></w:r></w:p>
                        <w:tbl><w:tr><w:tc><w:p><w:r><w:t>Col A</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Col B</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
                      </w:body>
                    </w:document>
                """.trimIndent(),
            ),
        )
        val blocks = parseDocxBlocks(docx)
        assertEquals(4, blocks.size)
        assertEquals(DocBlock.Heading(1, "Architecture"), blocks[0])
        assertEquals(DocBlock.Paragraph("Clean overview."), blocks[1])
        assertEquals(DocBlock.Bullet("Item one"), blocks[2])
        assertEquals(DocBlock.Table(listOf(listOf("Col A", "Col B"))), blocks[3])
    }

    @Test
    fun extractsFileLinksAndPreservesTranscriptToolsAndPlans() {
        val root = temp.newFolder("proj")
        val refs = extractReferencedTargets("Created [notes](docs/report.md) and `data/metrics.xlsx`, preview at http://localhost:5173/app")
        assertTrue(refs.any { it.target == "docs/report.md" && !it.isUrl })
        assertTrue(refs.any { it.target == "data/metrics.xlsx" && !it.isUrl })
        assertTrue(refs.any { it.target == "http://localhost:5173/app" && it.isUrl })
        assertEquals("src/Main.kt", resolveLocalTarget("${root.path}/src/Main.kt:42", root))

        val storeDir = temp.newFolder("store")
        val store = AgentTranscriptStore(storeDir)
        val tool = ToolItem(
            key = "t1",
            title = "Edited 2 files",
            kind = "edit",
            status = "completed",
            detail = "a.kt\nb.kt",
            added = 3,
            removed = 1,
            diff = "+ val ok = true\n- val ok = false",
            output = "done",
            files = listOf(ToolFileChange("a.kt", "update", "+ val ok = true", 1, 0)),
        )
        store.save(
            "w1",
            listOf(
                UserMessage("u1", "Build report"),
                AgentText("th1", "Checking directory", thought = true),
                tool,
                PlanItem("p1", listOf("Write CSV" to "completed")),
                AgentText("r1", "Created `report.xlsx`.", thought = false),
            ),
        )
        val restored = store.read("w1")
        assertEquals(5, restored.size)
        assertTrue((restored[1] as AgentText).thought)
        val restoredTool = restored[2] as ToolItem
        assertEquals(1, restoredTool.files.size)
        assertEquals("a.kt", restoredTool.files[0].path)
        assertEquals(3, restoredTool.added)
        assertTrue(restored[3] is PlanItem)
    }

    private fun writeZip(target: File, entries: Map<String, String>) {
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }
}
