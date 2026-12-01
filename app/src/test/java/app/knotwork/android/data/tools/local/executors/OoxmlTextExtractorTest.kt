package app.knotwork.android.data.tools.local.executors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Unit tests for [OoxmlTextExtractor] covering `.docx`, `.xlsx`, and `.pptx`
 * streaming plain-text extraction as well as Zip-Bomb, XXE, and corruption guards.
 */
class OoxmlTextExtractorTest {

    @Test
    fun `isSupportedExtension recognizes case-insensitive OOXML extensions only`() {
        assertTrue(OoxmlTextExtractor.isSupportedExtension("report.docx"))
        assertTrue(OoxmlTextExtractor.isSupportedExtension("dir/Budget.XLSX"))
        assertTrue(OoxmlTextExtractor.isSupportedExtension("deck.Pptx"))
        assertFalse(OoxmlTextExtractor.isSupportedExtension("notes.txt"))
        assertFalse(OoxmlTextExtractor.isSupportedExtension("legacy.doc"))
        assertFalse(OoxmlTextExtractor.isSupportedExtension("archive.zip"))
    }

    @Test
    fun `extractText parses docx paragraphs tables headers footers and skips deleted text`() {
        val bytes = buildZip(
            "word/header1.xml" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <w:hdr xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:p><w:r><w:t>Confidential Header</w:t></w:r></w:p>
                </w:hdr>
            """.trimIndent(),
            "word/document.xml" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                            xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006">
                  <w:body>
                    <w:p>
                      <w:r><w:t>Hello</w:t><w:tab/><w:t>World</w:t><w:br/><w:t>Line Two</w:t></w:r>
                      <w:del><w:r><w:delText>Deleted Draft</w:delText></w:r></w:del>
                      <w:r><w:instrText>HYPERLINK "https://example.com"</w:instrText></w:r>
                    </w:p>
                    <mc:AlternateContent>
                      <mc:Choice><w:p><w:r><w:t>Primary Shape Text</w:t></w:r></w:p></mc:Choice>
                      <mc:Fallback><w:p><w:r><w:t>Duplicate Fallback</w:t></w:r></w:p></mc:Fallback>
                    </mc:AlternateContent>
                    <w:tbl>
                      <w:tr>
                        <w:tc><w:p><w:r><w:t>Name</w:t></w:r></w:p></w:tc>
                        <w:tc><w:p><w:r><w:t>Score</w:t></w:r></w:p></w:tc>
                      </w:tr>
                      <w:tr>
                        <w:tc><w:p><w:r><w:t>Alice</w:t></w:r></w:p></w:tc>
                        <w:tc><w:p><w:r><w:t>98</w:t></w:r></w:p></w:tc>
                      </w:tr>
                    </w:tbl>
                  </w:body>
                </w:document>
            """.trimIndent(),
            "word/footnotes.xml" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <w:footnotes xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:footnote w:id="1"><w:p><w:r><w:t>Footnote ref</w:t></w:r></w:p></w:footnote>
                </w:footnotes>
            """.trimIndent(),
            "word/footer1.xml" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <w:ftr xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:p><w:r><w:t>Page 1</w:t></w:r></w:p>
                </w:ftr>
            """.trimIndent(),
        )

        val result = OoxmlTextExtractor.extractText("report.docx", bytes)
        assertTrue(result is OoxmlTextExtractor.ExtractResult.Success)
        val text = (result as OoxmlTextExtractor.ExtractResult.Success).text

        assertTrue(text.contains("Confidential Header"))
        assertTrue(text.contains("Hello\tWorld\nLine Two"))
        assertTrue(text.contains("Primary Shape Text"))
        assertTrue(text.contains("Name | Score\nAlice | 98"))
        assertTrue(text.contains("Footnote ref"))
        assertTrue(text.contains("Page 1"))
        assertFalse(text.contains("Deleted Draft"))
        assertFalse(text.contains("HYPERLINK"))
        assertFalse(text.contains("Duplicate Fallback"))
    }

    @Test
    fun `extractText parses xlsx workbook order sharedStrings late in zip inlineStr bool and sparse columns`() {
        // Put sheet2 and sheet1 BEFORE sharedStrings.xml to verify multi-pass resolution.
        val bytes = buildZip(
            "xl/worksheets/sheet2.xml" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1">
                      <c r="A1" t="inlineStr"><is><rPh sb="0" eb="1"><t>furigana</t></rPh><t>Inline OK</t></is></c>
                      <c r="C1" t="b"><v>1</v></c>
                    </row>
                  </sheetData>
                </worksheet>
            """.trimIndent(),
            "xl/worksheets/sheet1.xml" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1">
                      <c r="A1" t="s"><v>0</v></c>
                      <c r="B1"><f>SUM(1,2)</f><v>42.5</v></c>
                    </row>
                    <row r="2">
                      <c r="A2" t="s"><v>1</v></c>
                    </row>
                  </sheetData>
                </worksheet>
            """.trimIndent(),
            "xl/_rels/workbook.xml.rels" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rIdFirst" Target="worksheets/sheet2.xml"/>
                  <Relationship Id="rIdSecond" Target="/xl/worksheets/sheet1.xml"/>
                </Relationships>
            """.trimIndent(),
            "xl/workbook.xml" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets>
                    <sheet name="Overview" sheetId="2" r:id="rIdFirst"/>
                    <sheet name="Ledger" sheetId="1" r:id="rIdSecond"/>
                  </sheets>
                </workbook>
            """.trimIndent(),
            "xl/sharedStrings.xml" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <si><t>Total Revenue</t></si>
                  <si><r><t>Net </t></r><r><t>Profit</t></r><rPh sb="0" eb="2"><t>skip</t></rPh></si>
                </sst>
            """.trimIndent(),
        )

        val result = OoxmlTextExtractor.extractText("budget.xlsx", bytes)
        assertTrue(result is OoxmlTextExtractor.ExtractResult.Success)
        val expected = """
            ## Sheet: Overview
            Inline OK		TRUE

            ## Sheet: Ledger
            Total Revenue	42.5
            Net Profit
        """.trimIndent()
        assertEquals(expected, (result as OoxmlTextExtractor.ExtractResult.Success).text)
    }

    @Test
    fun `extractText sorts pptx slides numerically and extracts linked notes and tables`() {
        val slideXml: (String) -> String = { title ->
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>$title</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld>
            </p:sld>
            """.trimIndent()
        }

        val slide2WithTable = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree>
                <p:sp><p:txBody><a:p><a:r><a:t>Second Slide</a:t></a:r></a:p></p:txBody></p:sp>
                <p:graphicFrame><a:graphic><a:graphicData><a:tbl>
                  <a:tr>
                    <a:tc><a:txBody><a:p><a:r><a:t>Q1</a:t></a:r></a:p></a:txBody></a:tc>
                    <a:tc><a:txBody><a:p><a:r><a:t>120k</a:t></a:r></a:p></a:txBody></a:tc>
                  </a:tr>
                </a:tbl></a:graphicData></a:graphic></p:graphicFrame>
              </p:spTree></p:cSld>
            </p:sld>
        """.trimIndent()

        val bytes = buildZip(
            "ppt/slides/slide10.xml" to slideXml("Tenth Slide"),
            "ppt/slides/slide1.xml" to slideXml("First Slide"),
            "ppt/slides/slide2.xml" to slide2WithTable,
            "ppt/slides/_rels/slide2.xml.rels" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1"
                    Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesSlide"
                    Target="../notesSlides/notesSlide9.xml"/>
                </Relationships>
            """.trimIndent(),
            "ppt/notesSlides/notesSlide9.xml" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <p:notes xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                         xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
                  <p:cSld><p:spTree>
                    <p:sp>
                      <p:nvSpPr><p:cNvPr id="1" name=""/><p:cNvSpPr/><p:nvPr><p:ph type="sldNum"/></p:nvPr></p:nvSpPr>
                      <p:txBody><a:p><a:r><a:t>2</a:t></a:r></a:p></p:txBody>
                    </p:sp>
                    <p:sp>
                      <p:txBody><a:p><a:r><a:t>Mention Q1 growth.</a:t></a:r></a:p></p:txBody>
                    </p:sp>
                  </p:spTree></p:cSld>
                </p:notes>
            """.trimIndent(),
        )

        val result = OoxmlTextExtractor.extractText("deck.pptx", bytes)
        assertTrue(result is OoxmlTextExtractor.ExtractResult.Success)
        val expected = """
            ## Slide 1
            First Slide

            ## Slide 2
            Second Slide
            Q1 | 120k

            Notes:
            Mention Q1 growth.

            ## Slide 3
            Tenth Slide
        """.trimIndent()
        assertEquals(expected, (result as OoxmlTextExtractor.ExtractResult.Success).text)
    }

    @Test
    fun `extractText rejects corrupt or non-zip ole2 encrypted files`() {
        val oleHeader = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte())
        assertEquals(
            OoxmlTextExtractor.ExtractResult.UnsupportedOrCorrupt,
            OoxmlTextExtractor.extractText("locked.docx", oleHeader),
        )

        val emptyZip = buildZip("dummy.txt" to "not an office doc")
        assertEquals(
            OoxmlTextExtractor.ExtractResult.UnsupportedOrCorrupt,
            OoxmlTextExtractor.extractText("empty.docx", emptyZip),
        )
    }

    @Test
    fun `extractText enforces decompression cap on zip bombs`() {
        // Generate > 4 MiB uncompressed word/document.xml that compresses to a tiny zip payload.
        val repeatedParagraph = "<w:p><w:r><w:t>${"A".repeat(1024)}</w:t></w:r></w:p>"
        val largeXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?>""")
            append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")
            repeat(4500) { append(repeatedParagraph) }
            append("</w:body></w:document>")
        }
        val bytes = buildZip("word/document.xml" to largeXml)
        assertTrue(bytes.size < 200_000)

        assertEquals(
            OoxmlTextExtractor.ExtractResult.TooLarge,
            OoxmlTextExtractor.extractText("bomb.docx", bytes),
        )
    }

    @Test
    fun `extractText blocks xxe doctype declarations`() {
        val xxeXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE foo [<!ENTITY xxe SYSTEM "file:///etc/hosts">]>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body><w:p><w:r><w:t>&xxe;</w:t></w:r></w:p></w:body>
            </w:document>
        """.trimIndent()
        val bytes = buildZip("word/document.xml" to xxeXml)

        val result = OoxmlTextExtractor.extractText("xxe.docx", bytes)
        assertTrue(
            result == OoxmlTextExtractor.ExtractResult.UnsupportedOrCorrupt ||
                (result as? OoxmlTextExtractor.ExtractResult.Success)?.text?.contains("localhost") == false,
        )
    }

    private fun buildZip(vararg entries: Pair<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, content) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
