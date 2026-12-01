package app.knotwork.android.data.tools.local.executors

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/** Streaming SAX handler extracting slide and speaker-notes text + tables from PPTX XML parts. */
internal class PptxSlideXmlHandler(private val skipSlideNumbers: Boolean) : DefaultHandler() {
    private val sb = StringBuilder()
    private val shapeSb = StringBuilder()
    private var inShape = false
    private var skipShape = false
    private var skipDepth = 0
    private var inParagraph = false
    private var paragraphHasText = false
    private var captureText = false
    private var inCell = false
    private var cellIndexInRow = 0
    private var cellParagraphCount = 0

    override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
        val tag = OoxmlZipXml.localTag(localName, qName)
        if (skipDepth > 0 || tag == "Fallback") {
            skipDepth++
            return
        }
        when (tag) {
            "sp" -> startShape()
            "ph" -> if (skipSlideNumbers && inShape && attributes.getValue("type") == "sldNum") {
                skipShape = true
            }
            "tr" -> {
                cellIndexInRow = 0
                if (!inShape && sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
            }
            "tc" -> startTableCell()
            "p" -> startParagraph()
            "br" -> appendActive('\n')
            "t" -> if (!inShape || !skipShape) captureText = true
        }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        if (skipDepth > 0 || !captureText) return
        if (inShape && skipShape) return
        if (!inParagraph) return
        paragraphHasText = true
        if (inShape) {
            shapeSb.append(ch, start, length)
        } else {
            sb.append(ch, start, length)
        }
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
            "tr" -> if (!inShape && sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
            "sp" -> finishShape()
        }
    }

    fun resultText(): String = sb.toString().trim()

    private fun startShape() {
        inShape = true
        skipShape = false
        shapeSb.setLength(0)
    }

    private fun finishShape() {
        if (!inShape) return
        if (!skipShape) {
            val shapeText = shapeSb.toString().trim()
            if (shapeText.isNotEmpty()) {
                if (sb.isNotEmpty() && sb.last() != '\n') sb.append('\n')
                sb.append(shapeText)
            }
        }
        inShape = false
        skipShape = false
        shapeSb.setLength(0)
    }

    private fun startTableCell() {
        inCell = true
        cellParagraphCount = 0
        if (cellIndexInRow > 0) sb.append(" | ")
        cellIndexInRow++
    }

    private fun startParagraph() {
        inParagraph = true
        paragraphHasText = false
        if (inCell) {
            if (cellParagraphCount > 0 && sb.isNotEmpty() && sb.last() != ' ') sb.append(' ')
            cellParagraphCount++
        }
    }

    private fun endParagraph() {
        if (inParagraph && paragraphHasText && !inCell) {
            appendActive('\n')
        }
        inParagraph = false
        paragraphHasText = false
    }

    private fun appendActive(ch: Char) {
        val buf = if (inShape) shapeSb else sb
        if (buf.isNotEmpty() && buf.last() != ch) buf.append(ch)
    }
}

/** SAX handler reading ordered `<p:sldId r:id="..."/>` entries from `ppt/presentation.xml`. */
internal class PresentationXmlHandler(private val relIdsOut: MutableList<String>) : DefaultHandler() {
    override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
        if (OoxmlZipXml.localTag(localName, qName) != "sldId") return
        val relId = OoxmlZipXml.findRelationshipIdAttribute(attributes) ?: return
        relIdsOut.add(relId)
    }
}
