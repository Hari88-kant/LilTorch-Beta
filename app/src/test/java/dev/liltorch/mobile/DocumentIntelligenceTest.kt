package dev.liltorch.mobile

import dev.liltorch.mobile.data.docint.DocxParser
import dev.liltorch.mobile.data.docint.LegacyPdfTextExtractor
import dev.liltorch.mobile.data.docint.LocalBm25Retriever
import dev.liltorch.mobile.data.docint.SafeArchiveGuard
import dev.liltorch.mobile.data.docint.SpreadsheetAnalytics
import dev.liltorch.mobile.data.docint.TextAndCsvParser
import dev.liltorch.mobile.data.docint.XlsxParser
import dev.liltorch.mobile.domain.docint.AggregateOp
import dev.liltorch.mobile.domain.docint.DocSourceType
import dev.liltorch.mobile.domain.docint.DocumentResourceLimits
import dev.liltorch.mobile.domain.docint.FilterOp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class DocumentIntelligenceTest {

    @Test
    fun parsesSyntheticDocxHeadingsParagraphsAndTables() {
        val f = File.createTempFile("liltorch_test_", ".docx")
        try {
            ZipOutputStream(FileOutputStream(f)).use { zos ->
                putEntry(zos, "[Content_Types].xml", "<Types/>")
                putEntry(
                    zos, "word/document.xml",
                    """
                    <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                      <w:body>
                        <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Architecture</w:t></w:r></w:p>
                        <w:p><w:r><w:t>LilTorch runs offline on Snapdragon 7+ Gen 3.</w:t></w:r></w:p>
                        <w:tbl><w:tr><w:tc><w:p><w:r><w:t>Backend</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>HTP0</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
                      </w:body>
                    </w:document>
                    """.trimIndent()
                )
                // Simulate macro payload that must be skipped safely
                putEntry(zos, "word/vbaProject.bin", "fake-macro")
            }
            val parsed = DocxParser.parse(f, "doc1", "spec.docx")
            assertEquals(DocSourceType.DOCX, parsed.sourceType)
            assertTrue(parsed.chunks.any { it.heading == "Architecture" })
            assertTrue(parsed.chunks.any { it.text.contains("Snapdragon 7+ Gen 3") })
            assertTrue(parsed.chunks.any { it.text.contains("Backend | HTP0") })
            assertTrue(parsed.warnings.any { it.contains("Macro") })
        } finally {
            f.delete()
        }
    }

    @Test
    fun rejectsArchiveWithPathTraversal() {
        val f = File.createTempFile("liltorch_traversal_", ".zip")
        try {
            ZipOutputStream(FileOutputStream(f)).use { zos ->
                putEntry(zos, "../evil.xml", "<x/>")
            }
            ZipFile(f).use { zip ->
                val err = SafeArchiveGuard.validateArchive(zip, DocumentResourceLimits())
                assertNotNull(err)
                assertTrue(err!!.contains("unsafe path"))
            }
        } finally {
            f.delete()
        }
    }

    @Test
    fun parsesXlsxSharedStringsFormulasAndComputesAnalytics() {
        val f = File.createTempFile("liltorch_sales_", ".xlsx")
        try {
            ZipOutputStream(FileOutputStream(f)).use { zos ->
                putEntry(zos, "[Content_Types].xml", "<Types/>")
                putEntry(
                    zos, "xl/workbook.xml",
                    """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Sales" sheetId="1" r:id="rId1"/></sheets></workbook>"""
                )
                putEntry(
                    zos, "xl/_rels/workbook.xml.rels",
                    """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>"""
                )
                putEntry(
                    zos, "xl/sharedStrings.xml",
                    """<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><si><t>Region</t></si><si><t>Amount</t></si><si><t>South</t></si><si><t>North</t></si></sst>"""
                )
                putEntry(
                    zos, "xl/worksheets/sheet1.xml",
                    """
                    <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                      <sheetData>
                        <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>
                        <row r="2"><c r="A2" t="s"><v>2</v></c><c r="B2"><v>100</v></c></row>
                        <row r="3"><c r="A3" t="s"><v>2</v></c><c r="B3"><v>200</v></c></row>
                        <row r="4"><c r="A4" t="s"><v>3</v></c><c r="B4"><f>150+150</f><v>300</v></c></row>
                      </sheetData>
                    </worksheet>
                    """.trimIndent()
                )
            }
            val parsed = XlsxParser.parse(f, "xl1", "sales.xlsx")
            assertEquals(1, parsed.spreadsheetTables.size)
            val table = parsed.spreadsheetTables.first()
            assertEquals("Sales", table.sheetName)
            assertTrue(table.hasCachedFormulas)
            assertTrue(parsed.warnings.any { it.contains("NOT recalculated") })

            val amtIdx = SpreadsheetAnalytics.columnIndexOf(table, "Amount")
            val regIdx = SpreadsheetAnalytics.columnIndexOf(table, "Region")
            assertEquals(600.0, SpreadsheetAnalytics.aggregate(table, amtIdx, AggregateOp.SUM)!!.value, 0.001)
            assertEquals(200.0, SpreadsheetAnalytics.aggregate(table, amtIdx, AggregateOp.AVG)!!.value, 0.001)
            assertEquals(100.0, SpreadsheetAnalytics.aggregate(table, amtIdx, AggregateOp.MIN)!!.value, 0.001)
            assertEquals(300.0, SpreadsheetAnalytics.aggregate(table, amtIdx, AggregateOp.MAX)!!.value, 0.001)
            assertEquals(3.0, SpreadsheetAnalytics.aggregate(table, amtIdx, AggregateOp.COUNT)!!.value, 0.001)
            assertTrue(SpreadsheetAnalytics.aggregate(table, amtIdx, AggregateOp.SUM)!!.usedCachedFormulaValues)

            val southRows = SpreadsheetAnalytics.filterRows(table, regIdx, FilterOp.EQUALS, "South")
            assertEquals(2, southRows.size)
            val grouped = SpreadsheetAnalytics.groupBy(table, regIdx, amtIdx, AggregateOp.SUM)
            assertEquals("South", grouped.first().groupKey)
            assertEquals(300.0, grouped.first().value, 0.001)
        } finally {
            f.delete()
        }
    }

    @Test
    fun truncatesLargeCsvCleanlyWithinRowLimit() {
        val f = File.createTempFile("liltorch_big_", ".csv")
        try {
            f.bufferedWriter().use { w ->
                w.write("id,amount\n")
                for (i in 1..200) w.write("$i,${i * 10}\n")
            }
            val parsed = TextAndCsvParser.parseCsvOrTsv(
                f, "csv1", "big.csv", ',', DocSourceType.CSV,
                DocumentResourceLimits(maxSpreadsheetRowsPerSheet = 50)
            )
            assertTrue(parsed.spreadsheetTables.first().truncated)
            assertEquals(50, parsed.spreadsheetTables.first().rows.size)
        } finally {
            f.delete()
        }
    }

    @Test
    fun detectsEncryptedPdfAndExtractsLegacyTextOperators() {
        val enc = "%PDF-1.7\n1 0 obj << /Encrypt 5 0 R >> endobj\n".toByteArray(Charsets.ISO_8859_1)
        val tmp = File.createTempFile("enc_", ".pdf")
        try {
            tmp.writeBytes(enc)
            assertTrue(LegacyPdfTextExtractor.looksEncrypted(tmp))
            assertTrue(LegacyPdfTextExtractor.extractFromBytes(enc).isEmpty())
        } finally {
            tmp.delete()
        }

        val simple = "%PDF-1.4\n1 0 obj << /Length 30 >> stream\nBT (Hello LilTorch PDF) Tj ET\nendstream\n".toByteArray(Charsets.ISO_8859_1)
        val pages = LegacyPdfTextExtractor.extractFromBytes(simple)
        assertEquals(1, pages.size)
        assertTrue(pages.first().contains("Hello LilTorch PDF"))
    }

    @Test
    fun bm25RetrieverAttributesSourcesAndReportsInsufficientEvidence() {
        val f = File.createTempFile("md_", ".md")
        try {
            f.writeText(
                """
                # Battery Policy
                Benchmark runs stop at 42 degrees Celsius battery temperature.

                # Context Budget
                Default context length is 1024 tokens for 8 GB phones.
                """.trimIndent()
            )
            val parsed = TextAndCsvParser.parseTextOrMarkdown(f, "md1", "handbook.md", isMarkdown = true)
            val hit = LocalBm25Retriever.retrieve("battery temperature limit", parsed.chunks, tokenBudget = 200)
            assertFalse(hit.insufficientEvidence)
            assertTrue(hit.formattedUntrustedBlock.contains("<untrusted_document_evidence>"))
            assertTrue(hit.citations.any { it.contains("Battery Policy") })

            val miss = LocalBm25Retriever.retrieve("quantum entanglement spaceship", parsed.chunks, tokenBudget = 200)
            assertTrue(miss.insufficientEvidence)
        } finally {
            f.delete()
        }
    }

    private fun putEntry(zos: ZipOutputStream, name: String, content: String) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }
}
