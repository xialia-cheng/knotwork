package app.knotwork.android.data.tools.local.executors

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/** Streaming SAX handler extracting body, tables, headers, footers, and footnotes from Word XML parts. */
internal class DocxXmlHandler : DefaultHandler() {
    private val sb = StringBuilder()
    private var captureText = false
    private var skipDepth = 0
    private var tableDepth = 0
    private var inCell = false
    private var cellIndexInRow = 0
    private var cellParagraphCount = 0

    override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
        val tag = OoxmlZipXml.localTag(localName, qName)
        if (skipDepth > 0 || tag in SKIPPED_TAGS) {
            skipDepth++
            return
        }
        when (tag) {
            "tbl" -> tableDepth++
            "tr" -> startTableRow()
            "tc" -> startTableCell()
            "p" -> startParagraph()
            "br", "cr" -> appendLineBreak()
            "tab" -> sb.append('\t')
            "t" -> captureText = true
        }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        if (skipDepth == 0 && captureText) sb.append(ch, start, length)
    }

    override fun endElement(uri: String?, localName: String, qName: String) {
        val tag = OoxmlZipXml.localTag(localName, qName)
        if (skipDepth > 0) {
            skipDepth--
            return
        }
        when (tag) {
            "t" -> captureText = false
            "p" -> endParagraph()
            "tc" -> inCell = false
            "tr" -> trimTrailingHorizontalSpaceAndBreak()
            "tbl" -> {
                tableDepth = (tableDepth - 1).coerceAtLeast(0)
                appendParagraphBreak()
            }
        }
    }

    fun resultText(): String = sb.toString().trim()

    private fun startTableRow() {
        cellIndexInRow = 0
        if (sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
    }

    private fun startTableCell() {
        inCell = true
        cellParagraphCount = 0
        if (cellIndexInRow > 0) sb.append(" | ")
        cellIndexInRow++
    }

    private fun startParagraph() {
        if (inCell) {
            if (cellParagraphCount > 0 && sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
            cellParagraphCount++
        }
    }

    private fun endParagraph() {
        if (!inCell) appendParagraphBreak()
    }

    private fun appendLineBreak() {
        sb.append(if (inCell) ' ' else '\n')
    }

    private fun appendParagraphBreak() {
        if (sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
    }

    private fun trimTrailingHorizontalSpaceAndBreak() {
        while (sb.isNotEmpty() && sb.last() == ' ') {
            sb.deleteCharAt(sb.lastIndex)
        }
        appendParagraphBreak()
    }

    private companion object {
        val SKIPPED_TAGS = setOf("del", "moveFrom", "instrText", "Fallback")
    }
}
