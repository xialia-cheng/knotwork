package app.knotwork.android.data.tools.local.executors

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/** Streaming SAX handler formatting XLSX worksheet cells into aligned tab-separated rows. */
internal class WorksheetXmlHandler(private val sharedStrings: List<String>) : DefaultHandler() {
    private val sheetSb = StringBuilder()
    private val rowSb = StringBuilder()
    private val cellValueSb = StringBuilder()
    private val inlineTextSb = StringBuilder()
    private var inRow = false
    private var inCell = false
    private var cellType = ""
    private var cellColIndex = -1
    private var nextSequentialCol = 0
    private var lastWrittenCol = -1
    private var captureValue = false
    private var inInlineString = false
    private var captureInlineText = false
    private var rowHasNonEmptyCell = false
    private var skipDepth = 0

    override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
        val tag = OoxmlZipXml.localTag(localName, qName)
        if (skipDepth > 0 || tag == "rPh") {
            skipDepth++
            return
        }
        when (tag) {
            "row" -> startRow()
            "c" -> startCell(attributes)
            "v" -> if (inCell) {
                captureValue = true
                cellValueSb.setLength(0)
            }
            "is" -> if (inCell) {
                inInlineString = true
                inlineTextSb.setLength(0)
            }
            "t" -> if (inInlineString) captureInlineText = true
        }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        if (skipDepth > 0) return
        when {
            captureValue -> cellValueSb.append(ch, start, length)
            captureInlineText -> inlineTextSb.append(ch, start, length)
        }
    }

    override fun endElement(uri: String?, localName: String, qName: String) {
        val tag = OoxmlZipXml.localTag(localName, qName)
        if (skipDepth > 0) {
            skipDepth--
            return
        }
        when (tag) {
            "t" -> captureInlineText = false
            "is" -> inInlineString = false
            "v" -> captureValue = false
            "c" -> finishCell()
            "row" -> finishRow()
        }
    }

    fun resultText(): String = sheetSb.toString().trim()

    private fun startRow() {
        inRow = true
        rowSb.setLength(0)
        nextSequentialCol = 0
        lastWrittenCol = -1
        rowHasNonEmptyCell = false
    }

    private fun startCell(attributes: Attributes) {
        inCell = true
        cellType = attributes.getValue("t").orEmpty()
        val parsedCol = parseColumnIndex(attributes.getValue("r"))
        cellColIndex = if (parsedCol >= 0) parsedCol else nextSequentialCol
        nextSequentialCol = cellColIndex + 1
        cellValueSb.setLength(0)
        inlineTextSb.setLength(0)
        captureValue = false
        inInlineString = false
        captureInlineText = false
    }

    private fun finishCell() {
        if (!inCell) return
        val formatted = resolveCellText()
        if (formatted.isNotEmpty()) {
            appendGapTabs(cellColIndex)
            rowSb.append(formatted)
            lastWrittenCol = cellColIndex.coerceAtLeast(lastWrittenCol)
            rowHasNonEmptyCell = true
        }
        inCell = false
    }

    private fun resolveCellText(): String {
        val raw = when (cellType) {
            "s" -> resolveSharedString(cellValueSb.toString().trim())
            "inlineStr" -> inlineTextSb.toString()
            "b" -> when (cellValueSb.toString().trim()) {
                "1" -> "TRUE"
                "0" -> "FALSE"
                else -> cellValueSb.toString().trim()
            }
            else -> cellValueSb.toString().trim()
        }
        return raw.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()
    }

    private fun resolveSharedString(rawIndex: String): String {
        val idx = rawIndex.toIntOrNull() ?: return ""
        return sharedStrings.getOrNull(idx).orEmpty()
    }

    private fun appendGapTabs(targetCol: Int) {
        val gaps = if (lastWrittenCol < 0) {
            targetCol.coerceIn(0, MAX_SHEET_EMPTY_COLUMN_GAP)
        } else {
            (targetCol - lastWrittenCol).coerceIn(1, MAX_SHEET_EMPTY_COLUMN_GAP)
        }
        repeat(gaps) { rowSb.append('\t') }
    }

    private fun finishRow() {
        if (!inRow) return
        if (rowHasNonEmptyCell) {
            if (sheetSb.isNotEmpty()) sheetSb.append('\n')
            sheetSb.append(rowSb)
        }
        inRow = false
    }

    private fun parseColumnIndex(ref: String?): Int {
        if (ref.isNullOrEmpty()) return -1
        var result = 0
        var hasLetters = false
        for (ch in ref) {
            if (ch !in 'A'..'Z' && ch !in 'a'..'z') break
            hasLetters = true
            val upper = ch.uppercaseChar()
            result = result * ALPHA_RADIX + (upper - 'A' + 1)
        }
        return if (hasLetters) result - 1 else -1
    }

    private companion object {
        const val MAX_SHEET_EMPTY_COLUMN_GAP: Int = 64
        const val ALPHA_RADIX: Int = 26
    }
}

/** Workbook `<sheet>` metadata binding display name to relationship id. */
internal data class WorkbookSheetRef(val name: String, val relId: String)

/** SAX handler reading ordered sheet references from `xl/workbook.xml`. */
internal class WorkbookXmlHandler(private val out: MutableList<WorkbookSheetRef>) : DefaultHandler() {
    override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
        if (OoxmlZipXml.localTag(localName, qName) != "sheet") return
        val name = attributes.getValue("name").orEmpty()
        val relId = OoxmlZipXml.findRelationshipIdAttribute(attributes) ?: return
        out.add(WorkbookSheetRef(name = name, relId = relId))
    }
}

/** SAX handler collecting `xl/sharedStrings.xml` entries while skipping phonetic `<rPh>` runs. */
internal class SharedStringsHandler(private val out: MutableList<String>) : DefaultHandler() {
    private val current = StringBuilder()
    private var inItem = false
    private var inText = false
    private var skipDepth = 0

    override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
        val tag = OoxmlZipXml.localTag(localName, qName)
        if (skipDepth > 0 || tag == "rPh") {
            skipDepth++
            return
        }
        when (tag) {
            "si" -> {
                inItem = true
                current.setLength(0)
            }
            "t" -> if (inItem) inText = true
        }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        if (skipDepth == 0 && inItem && inText) current.append(ch, start, length)
    }

    override fun endElement(uri: String?, localName: String, qName: String) {
        val tag = OoxmlZipXml.localTag(localName, qName)
        if (skipDepth > 0) {
            skipDepth--
            return
        }
        when (tag) {
            "t" -> inText = false
            "si" -> {
                if (out.size < OoxmlZipXml.MAX_SHARED_STRINGS) out.add(current.toString())
                inItem = false
            }
        }
    }
}
