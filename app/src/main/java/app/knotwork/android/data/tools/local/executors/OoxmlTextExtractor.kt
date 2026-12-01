package app.knotwork.android.data.tools.local.executors

import org.xml.sax.SAXException
import java.util.Locale
import java.util.zip.ZipException

/**
 * Zero-dependency streaming OOXML (`.docx`, `.xlsx`, `.pptx`) plain-text extractor.
 *
 * Uses JDK `ZipInputStream` + XXE-hardened `SAXParserFactory` via [OoxmlZipXml] with strict
 * compressed/decompressed bounds to avoid third-party dependencies, binary bloat, and
 * Zip-Bomb / XXE attack vectors.
 */
internal object OoxmlTextExtractor {

    const val MAX_COMPRESSED_BYTES: Long = OoxmlZipXml.MAX_COMPRESSED_BYTES
    const val MAX_OUTPUT_CHARS: Int = 1_000_000

    private val SLIDE_NUMBER_REGEX = Regex("""slide(\d+)\.xml$""")
    private val NOTES_NUMBER_REGEX = Regex("""notesSlide(\d+)\.xml$""")
    private val HEADER_NUMBER_REGEX = Regex("""header(\d+)\.xml$""")
    private val FOOTER_NUMBER_REGEX = Regex("""footer(\d+)\.xml$""")
    private val WORKSHEET_NUMBER_REGEX = Regex("""sheet(\d+)\.xml$""")

    enum class Format {
        DOCX,
        XLSX,
        PPTX,
    }

    sealed class ExtractResult {
        data class Success(val text: String) : ExtractResult()
        data object TooLarge : ExtractResult()
        data object UnsupportedOrCorrupt : ExtractResult()
    }

    private data class OrderedSheet(val name: String, val path: String)

    fun isSupportedExtension(path: String): Boolean = formatForPath(path) != null

    fun formatForPath(path: String): Format? {
        val fileName = path.substringAfterLast('/').substringAfterLast('\\')
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "docx" -> Format.DOCX
            "xlsx" -> Format.XLSX
            "pptx" -> Format.PPTX
            else -> null
        }
    }

    fun extractText(path: String, bytes: ByteArray): ExtractResult {
        val format = formatForPath(path) ?: return ExtractResult.UnsupportedOrCorrupt
        if (bytes.size.toLong() > MAX_COMPRESSED_BYTES) return ExtractResult.TooLarge
        return try {
            val extracted = when (format) {
                Format.DOCX -> extractDocx(bytes)
                Format.XLSX -> extractXlsx(bytes)
                Format.PPTX -> extractPptx(bytes)
            }
            if (extracted == null) {
                ExtractResult.UnsupportedOrCorrupt
            } else {
                ExtractResult.Success(boundOutput(extracted))
            }
        } catch (_: OoxmlZipXml.ZipSecurityLimitException) {
            ExtractResult.TooLarge
        } catch (_: ZipException) {
            ExtractResult.UnsupportedOrCorrupt
        } catch (_: SAXException) {
            ExtractResult.UnsupportedOrCorrupt
        }
    }

    private fun boundOutput(text: String): String {
        val trimmed = text.trimEnd()
        if (trimmed.length <= MAX_OUTPUT_CHARS) return trimmed
        return trimmed.substring(0, MAX_OUTPUT_CHARS) +
            "\n[... extracted document text truncated at $MAX_OUTPUT_CHARS chars]"
    }

    private fun extractDocx(bytes: ByteArray): String? {
        val parts = LinkedHashMap<String, String>()
        val parser = OoxmlZipXml.createSecureSaxParser()
        val budget = OoxmlZipXml.DecompressionBudget()
        OoxmlZipXml.forEachZipEntry(bytes) { entryName, zipStream, claimedSize ->
            if (isDocxTextPart(entryName)) {
                val handler = DocxXmlHandler()
                OoxmlZipXml.parseZipEntryXml(parser, zipStream, claimedSize, budget, handler)
                parts[entryName] = handler.resultText()
            }
        }
        if ("word/document.xml" !in parts) return null
        return assembleDocxParts(parts)
    }

    private fun isDocxTextPart(entryName: String): Boolean = entryName == "word/document.xml" ||
        entryName == "word/footnotes.xml" ||
        entryName == "word/endnotes.xml" ||
        (entryName.startsWith("word/header") && HEADER_NUMBER_REGEX.containsMatchIn(entryName)) ||
        (entryName.startsWith("word/footer") && FOOTER_NUMBER_REGEX.containsMatchIn(entryName))

    private fun assembleDocxParts(parts: Map<String, String>): String {
        val ordered = ArrayList<String>()
        val headers = OoxmlZipXml.sortedNumberedKeys(parts.keys, "word/header", HEADER_NUMBER_REGEX)
        val footers = OoxmlZipXml.sortedNumberedKeys(parts.keys, "word/footer", FOOTER_NUMBER_REGEX)
        for (key in headers) OoxmlZipXml.addIfNotBlank(ordered, parts[key])
        OoxmlZipXml.addIfNotBlank(ordered, parts["word/document.xml"])
        OoxmlZipXml.addIfNotBlank(ordered, parts["word/footnotes.xml"])
        OoxmlZipXml.addIfNotBlank(ordered, parts["word/endnotes.xml"])
        for (key in footers) OoxmlZipXml.addIfNotBlank(ordered, parts[key])
        return ordered.joinToString(separator = "\n\n")
    }

    private fun extractXlsx(bytes: ByteArray): String? {
        val parser = OoxmlZipXml.createSecureSaxParser()
        val sharedStrings = ArrayList<String>()
        val workbookSheets = ArrayList<WorkbookSheetRef>()
        val relTargets = HashMap<String, String>()
        val discoveredSheetPaths = ArrayList<String>()
        val metadataBudget = OoxmlZipXml.DecompressionBudget()
        var sawWorkbookOrSheet = false

        OoxmlZipXml.forEachZipEntry(bytes) { entryName, zipStream, claimedSize ->
            when {
                entryName == "xl/workbook.xml" -> {
                    sawWorkbookOrSheet = true
                    val handler = WorkbookXmlHandler(workbookSheets)
                    OoxmlZipXml.parseZipEntryXml(parser, zipStream, claimedSize, metadataBudget, handler)
                }
                entryName == "xl/_rels/workbook.xml.rels" -> {
                    val handler = RelsXmlHandler(relTargets)
                    OoxmlZipXml.parseZipEntryXml(parser, zipStream, claimedSize, metadataBudget, handler)
                }
                entryName == "xl/sharedStrings.xml" -> {
                    val handler = SharedStringsHandler(sharedStrings)
                    OoxmlZipXml.parseZipEntryXml(parser, zipStream, claimedSize, metadataBudget, handler)
                }
                entryName.startsWith("xl/worksheets/") && entryName.endsWith(".xml") -> {
                    sawWorkbookOrSheet = true
                    discoveredSheetPaths.add(entryName)
                }
            }
        }
        if (!sawWorkbookOrSheet) return null

        val orderedSheets = resolveOrderedSheets(workbookSheets, relTargets, discoveredSheetPaths)
        if (orderedSheets.isEmpty()) return null

        val sheetTexts = HashMap<String, String>()
        val sheetPathsSet = orderedSheets.mapTo(HashSet()) { it.path }
        val sheetsBudget = OoxmlZipXml.DecompressionBudget()
        OoxmlZipXml.forEachZipEntry(bytes) { entryName, zipStream, claimedSize ->
            if (entryName in sheetPathsSet) {
                val handler = WorksheetXmlHandler(sharedStrings)
                OoxmlZipXml.parseZipEntryXml(parser, zipStream, claimedSize, sheetsBudget, handler)
                sheetTexts[entryName] = handler.resultText()
            }
        }
        if (sheetTexts.isEmpty()) return null
        return assembleXlsxSheets(orderedSheets, sheetTexts)
    }

    private fun resolveOrderedSheets(
        workbookSheets: List<WorkbookSheetRef>,
        relTargets: Map<String, String>,
        discoveredSheetPaths: List<String>,
    ): List<OrderedSheet> {
        val ordered = ArrayList<OrderedSheet>()
        val seenPaths = HashSet<String>()
        for (sheet in workbookSheets) {
            val rawTarget = relTargets[sheet.relId] ?: continue
            val normalized = OoxmlZipXml.normalizeZipTarget("xl/", rawTarget)
            if (seenPaths.add(normalized)) {
                ordered.add(OrderedSheet(name = sheet.name, path = normalized))
            }
        }
        val remaining = discoveredSheetPaths
            .filter { it !in seenPaths }
            .sortedBy { OoxmlZipXml.extractTrailingNumber(it, WORKSHEET_NUMBER_REGEX) }
        for (path in remaining) {
            val fallbackName = path.substringAfterLast('/').removeSuffix(".xml")
            ordered.add(OrderedSheet(name = fallbackName, path = path))
        }
        return ordered
    }

    private fun assembleXlsxSheets(orderedSheets: List<OrderedSheet>, sheetTexts: Map<String, String>): String {
        val sections = ArrayList<String>()
        for (sheet in orderedSheets) {
            val content = sheetTexts[sheet.path] ?: continue
            val body = content.ifBlank { "(empty sheet)" }
            sections.add("## Sheet: ${sheet.name}\n$body")
        }
        return sections.joinToString(separator = "\n\n")
    }

    private fun extractPptx(bytes: ByteArray): String? {
        val parser = OoxmlZipXml.createSecureSaxParser()
        val budget = OoxmlZipXml.DecompressionBudget()
        val presentationRelIds = ArrayList<String>()
        val presentationRels = HashMap<String, String>()
        val slidesByPath = HashMap<String, String>()
        val notesByPath = HashMap<String, String>()
        val slideToNotesPath = HashMap<String, String>()
        var sawSlideOrPresentation = false

        OoxmlZipXml.forEachZipEntry(bytes) { entryName, zipStream, claimedSize ->
            when {
                entryName == "ppt/presentation.xml" -> {
                    sawSlideOrPresentation = true
                    val handler = PresentationXmlHandler(presentationRelIds)
                    OoxmlZipXml.parseZipEntryXml(parser, zipStream, claimedSize, budget, handler)
                }
                entryName == "ppt/_rels/presentation.xml.rels" -> {
                    val handler = RelsXmlHandler(presentationRels)
                    OoxmlZipXml.parseZipEntryXml(parser, zipStream, claimedSize, budget, handler)
                }
                isSlideXml(entryName) -> {
                    sawSlideOrPresentation = true
                    val handler = PptxSlideXmlHandler(skipSlideNumbers = false)
                    OoxmlZipXml.parseZipEntryXml(parser, zipStream, claimedSize, budget, handler)
                    slidesByPath[entryName] = handler.resultText()
                }
                isNotesSlideXml(entryName) -> {
                    val handler = PptxSlideXmlHandler(skipSlideNumbers = true)
                    OoxmlZipXml.parseZipEntryXml(parser, zipStream, claimedSize, budget, handler)
                    notesByPath[entryName] = handler.resultText()
                }
                isSlideRelsXml(entryName) -> {
                    val rels = HashMap<String, String>()
                    val handler = RelsXmlHandler(rels, typeContains = "notesSlide")
                    OoxmlZipXml.parseZipEntryXml(parser, zipStream, claimedSize, budget, handler)
                    val slidePath = "ppt/slides/" + entryName.substringAfterLast('/').removeSuffix(".rels")
                    val target = rels.values.firstOrNull()
                    if (target != null) {
                        slideToNotesPath[slidePath] = OoxmlZipXml.normalizeZipTarget("ppt/slides/", target)
                    }
                }
            }
        }
        if (!sawSlideOrPresentation || slidesByPath.isEmpty()) return null
        val orderedSlides = resolveOrderedSlides(presentationRelIds, presentationRels, slidesByPath.keys)
        return assemblePptxSlides(orderedSlides, slidesByPath, notesByPath, slideToNotesPath)
    }

    private fun isSlideXml(entryName: String): Boolean =
        entryName.startsWith("ppt/slides/slide") && SLIDE_NUMBER_REGEX.containsMatchIn(entryName)

    private fun isNotesSlideXml(entryName: String): Boolean =
        entryName.startsWith("ppt/notesSlides/notesSlide") && NOTES_NUMBER_REGEX.containsMatchIn(entryName)

    private fun isSlideRelsXml(entryName: String): Boolean =
        entryName.startsWith("ppt/slides/_rels/slide") && entryName.endsWith(".xml.rels")

    private fun resolveOrderedSlides(
        presentationRelIds: List<String>,
        presentationRels: Map<String, String>,
        discoveredSlides: Set<String>,
    ): List<String> {
        val ordered = ArrayList<String>()
        val seen = HashSet<String>()
        for (relId in presentationRelIds) {
            val rawTarget = presentationRels[relId] ?: continue
            val normalized = OoxmlZipXml.normalizeZipTarget("ppt/", rawTarget)
            if (normalized in discoveredSlides && seen.add(normalized)) {
                ordered.add(normalized)
            }
        }
        val remaining = discoveredSlides
            .filter { it !in seen }
            .sortedBy { OoxmlZipXml.extractTrailingNumber(it, SLIDE_NUMBER_REGEX) }
        ordered.addAll(remaining)
        return ordered
    }

    private fun assemblePptxSlides(
        orderedSlides: List<String>,
        slidesByPath: Map<String, String>,
        notesByPath: Map<String, String>,
        slideToNotesPath: Map<String, String>,
    ): String {
        val sections = ArrayList<String>()
        orderedSlides.forEachIndexed { index, slidePath ->
            val slideText = slidesByPath[slidePath].orEmpty().ifBlank { "(empty slide)" }
            val fallbackNotesPath = "ppt/notesSlides/notesSlide${
                OoxmlZipXml.extractTrailingNumber(slidePath, SLIDE_NUMBER_REGEX)
            }.xml"
            val notesPath = slideToNotesPath[slidePath] ?: fallbackNotesPath
            val notesText = notesByPath[notesPath].orEmpty()
            val section = if (notesText.isNotBlank()) {
                "## Slide ${index + 1}\n$slideText\n\nNotes:\n$notesText"
            } else {
                "## Slide ${index + 1}\n$slideText"
            }
            sections.add(section)
        }
        return sections.joinToString(separator = "\n\n")
    }
}
