package app.knotwork.android.data.tools.local.executors

import org.xml.sax.Attributes
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource
import org.xml.sax.SAXNotRecognizedException
import org.xml.sax.SAXNotSupportedException
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.StringReader
import java.util.zip.ZipInputStream
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParser
import javax.xml.parsers.SAXParserFactory

/**
 * Shared ZIP-bomb bounds, non-closing entry reader, XXE-hardened SAX factory, and
 * path/attribute helpers for [OoxmlTextExtractor].
 */
internal object OoxmlZipXml {

    const val MAX_COMPRESSED_BYTES: Long = 16L * 1024L * 1024L
    const val MAX_SHARED_STRINGS: Int = 100_000

    private const val MAX_ENTRIES: Int = 512
    private const val MAX_ENTRY_DECOMPRESSED_BYTES: Long = 4L * 1024L * 1024L
    private const val MAX_TOTAL_DECOMPRESSED_BYTES: Long = 16L * 1024L * 1024L

    /** Thrown when compressed entry count or decompressed XML bytes exceed safety ceilings. */
    class ZipSecurityLimitException : RuntimeException()

    /** Mutable archive-wide decompressed byte counter shared across parsed XML parts. */
    class DecompressionBudget {
        var totalBytes: Long = 0L
    }

    private class BoundedNonClosingInputStream(delegate: InputStream, private val budget: DecompressionBudget) :
        FilterInputStream(delegate) {
        private var entryBytes: Long = 0L

        override fun read(): Int {
            val byte = super.read()
            if (byte != -1) accountBytes(1L)
            return byte
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = super.read(b, off, len)
            if (count > 0) accountBytes(count.toLong())
            return count
        }

        override fun close() {
            // Keep underlying ZipInputStream open across archive entries.
        }

        private fun accountBytes(delta: Long) {
            entryBytes += delta
            budget.totalBytes += delta
            if (entryBytes > MAX_ENTRY_DECOMPRESSED_BYTES || budget.totalBytes > MAX_TOTAL_DECOMPRESSED_BYTES) {
                throw ZipSecurityLimitException()
            }
        }
    }

    /** Iterates ZIP entries up to [MAX_ENTRIES] and invokes [action] on non-directory entries. */
    fun forEachZipEntry(
        bytes: ByteArray,
        action: (entryName: String, zipStream: ZipInputStream, claimedSize: Long) -> Unit,
    ) {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entryCount = 0
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ENTRIES) throw ZipSecurityLimitException()
                if (!entry.isDirectory) {
                    val normalizedName = entry.name.trimStart('/').replace('\\', '/')
                    action(normalizedName, zis, entry.size)
                }
                zis.closeEntry()
            }
        }
    }

    /** Parses one OOXML ZIP entry with [parser] under entry and total decompression caps. */
    fun parseZipEntryXml(
        parser: SAXParser,
        zipStream: ZipInputStream,
        claimedSize: Long,
        budget: DecompressionBudget,
        handler: DefaultHandler,
    ) {
        if (claimedSize > MAX_ENTRY_DECOMPRESSED_BYTES) throw ZipSecurityLimitException()
        val bounded = BoundedNonClosingInputStream(zipStream, budget)
        parser.parse(InputSource(bounded), handler)
    }

    /** Builds a namespace-aware [SAXParser] hardened against XXE and external DTD resolution. */
    fun createSecureSaxParser(): SAXParser {
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
        }
        setFeatureSafely(factory, "http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeatureSafely(factory, "http://xml.org/sax/features/external-general-entities", false)
        setFeatureSafely(factory, "http://xml.org/sax/features/external-parameter-entities", false)
        setFeatureSafely(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        setXIncludeOffSafely(factory)
        return factory.newSAXParser().apply {
            xmlReader.entityResolver = EntityResolver { _, _ -> InputSource(StringReader("")) }
        }
    }

    private fun setFeatureSafely(factory: SAXParserFactory, name: String, enabled: Boolean) {
        try {
            factory.setFeature(name, enabled)
        } catch (_: ParserConfigurationException) {
            // Android Expat omits some Xerces feature strings; entityResolver guards DTD/external entities.
        } catch (_: SAXNotRecognizedException) {
        } catch (_: SAXNotSupportedException) {
        }
    }

    private fun setXIncludeOffSafely(factory: SAXParserFactory) {
        try {
            factory.isXIncludeAware = false
        } catch (_: UnsupportedOperationException) {
        }
    }

    /** Returns [keys] matching [prefix] and [regex] sorted numerically by the captured integer. */
    fun sortedNumberedKeys(keys: Set<String>, prefix: String, regex: Regex): List<String> =
        keys.filter { it.startsWith(prefix) && regex.containsMatchIn(it) }
            .sortedBy { extractTrailingNumber(it, regex) }

    /** Extracts the captured trailing integer from [path], defaulting to [Int.MAX_VALUE]. */
    fun extractTrailingNumber(path: String, regex: Regex): Int =
        regex.find(path)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: Int.MAX_VALUE

    /** Appends [text] to [target] when non-blank. */
    fun addIfNotBlank(target: MutableList<String>, text: String?) {
        if (!text.isNullOrBlank()) target.add(text)
    }

    /** Resolves relative OPC relationship targets against [baseDir] without path traversal. */
    fun normalizeZipTarget(baseDir: String, rawTarget: String): String {
        val cleaned = rawTarget.replace('\\', '/')
        val combined = if (cleaned.startsWith("/")) {
            cleaned.trimStart('/')
        } else {
            baseDir + cleaned
        }
        val stack = ArrayDeque<String>()
        for (segment in combined.split('/')) {
            when {
                segment.isEmpty() || segment == "." -> Unit
                segment == ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(segment)
            }
        }
        return stack.joinToString(separator = "/")
    }

    /** Extracts unqualified XML tag name with namespace-aware / prefixed fallback. */
    fun localTag(localName: String, qName: String): String = localName.ifEmpty { qName.substringAfter(':') }

    /** Finds the `r:id` relationship identifier attribute across namespace variants. */
    fun findRelationshipIdAttribute(attributes: Attributes): String? {
        for (i in 0 until attributes.length) {
            val qName = attributes.getQName(i)
            val local = attributes.getLocalName(i)
            if (qName == "r:id" || (local == "id" && attributes.getURI(i).contains("relationships"))) {
                return attributes.getValue(i)
            }
        }
        return null
    }
}

/** SAX handler for Open Packaging Conventions `.rels` files mapping `Id -> Target`. */
internal class RelsXmlHandler(
    private val relIdToTarget: MutableMap<String, String>,
    private val typeContains: String? = null,
) : DefaultHandler() {
    override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
        if (OoxmlZipXml.localTag(localName, qName) != "Relationship") return
        val id = attributes.getValue("Id") ?: return
        val target = attributes.getValue("Target") ?: return
        val type = attributes.getValue("Type").orEmpty()
        if (typeContains == null || type.contains(typeContains, ignoreCase = true)) {
            relIdToTarget[id] = target
        }
    }
}
