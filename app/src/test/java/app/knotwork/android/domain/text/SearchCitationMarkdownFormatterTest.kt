package app.knotwork.android.domain.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests for [SearchCitationMarkdownFormatter] covering citation links, escaping, HTTP(S) validation, deduplication, and empty/error states. */
class SearchCitationMarkdownFormatterTest {

    @Test
    fun `formats canonical SerpApi citation json with standalone link and escaped summary`() {
        val raw =
            """{"source":"SerpApi","results":[{"title":"Official source","url":"https://example.com/paper","summary":"Abstract"}]}"""

        val formatted = SearchCitationMarkdownFormatter.formatIfSearchResult(raw)

        assertTrue(formatted.contains("**SerpApi**"))
        assertTrue(formatted.contains("1. [Official source](https://example.com/paper)"))
        assertTrue(formatted.contains("""https\://example\.com/paper"""))
        assertTrue(formatted.contains("Abstract"))
        assertFalse(formatted.contains("\"summary\""))
    }

    @Test
    fun `preserves query parameters fragments and parentheses while encoding unmatched parens`() {
        val urlWithParams = "https://example.com/search?q=a+b&lang=zh&page=2#sec-1"
        val urlWithBalancedParens = "https://en.wikipedia.org/wiki/Knot_(mathematics)?foo=(bar)"
        val urlWithUnbalancedParen = "https://example.com/item_(1?tab=2"
        val urlWithMismatchedOrder = "https://example.com/a)b("
        val raw =
            """{"source":"SerpApi","results":[""" +
                """{"title":"Query","url":"$urlWithParams","summary":"With params"},""" +
                """{"title":"Wiki","url":"$urlWithBalancedParens","summary":"Balanced parens"},""" +
                """{"title":"Edge","url":"$urlWithUnbalancedParen","summary":"Unbalanced paren"},""" +
                """{"title":"Mismatch","url":"$urlWithMismatchedOrder","summary":"Mismatched parens"}""" +
                """]}"""

        val formatted = SearchCitationMarkdownFormatter.formatIfSearchResult(raw)

        assertTrue(formatted.contains("[Query]($urlWithParams)"))
        assertTrue(formatted.contains("[Wiki]($urlWithBalancedParens)"))
        assertTrue(formatted.contains("[Edge](https://example.com/item_%281?tab=2)"))
        assertTrue(formatted.contains("[Mismatch](https://example.com/a%29b%28)"))
        assertTrue(formatted.contains(SearchCitationMarkdownFormatter.escapePlainText(urlWithParams)))
        assertTrue(formatted.contains(SearchCitationMarkdownFormatter.escapePlainText(urlWithBalancedParens)))
        assertTrue(formatted.contains(SearchCitationMarkdownFormatter.escapePlainText(urlWithUnbalancedParen)))
    }

    @Test
    fun `deduplicates repeated URLs and rejects invalid or unsafe schemes`() {
        val valid = "https://example.com/paper"
        val raw =
            """{"source":"SerpApi","results":[""" +
                """{"title":"JS","url":"javascript:alert(1)","summary":"bad"},""" +
                """{"title":"File","url":"file:///etc/passwd","summary":"bad"},""" +
                """{"title":"FTP","url":"ftp://example.com/a","summary":"bad"},""" +
                """{"title":"UserInfo","url":"https://user:pass@example.com/a","summary":"bad"},""" +
                """{"title":"Relative","url":"/relative/path","summary":"bad"},""" +
                """{"title":"Control","url":"https://example.com/bad\nline","summary":"bad"},""" +
                """{"title":"First","url":"$valid","summary":"Kept"},""" +
                """{"title":"Duplicate","url":"$valid","summary":"Dropped dup"}""" +
                """]}"""

        val formatted = SearchCitationMarkdownFormatter.formatIfSearchResult(raw)

        assertTrue(formatted.contains("1. [First]($valid)"))
        assertFalse(formatted.contains("Duplicate"))
        assertFalse(formatted.contains("javascript:"))
        assertFalse(formatted.contains("file:///"))
        assertFalse(formatted.contains("ftp://"))
        assertFalse(formatted.contains("user:pass"))
        assertFalse(formatted.contains("/relative/path"))
    }

    @Test
    fun `handles empty results and all-invalid results without emitting links`() {
        val empty = """{"source":"SerpApi","results":[]}"""
        val allInvalid = """{"source":"SerpApi","results":[{"title":"Bad","url":"javascript:alert(1)"}]}"""

        for (raw in listOf(empty, allInvalid)) {
            val formatted = SearchCitationMarkdownFormatter.formatIfSearchResult(raw)
            assertTrue(formatted.contains("**SerpApi**"))
            assertTrue(formatted.contains("No results found"))
            assertFalse(formatted.contains("http"))
            assertFalse(formatted.contains("javascript:"))
        }
    }

    @Test
    fun `formats error payload with escaped plain text and no links`() {
        val raw =
            """{"source":"SerpApi","error":"Check [docs](https://evil.example) & *quota*\n# fake","results":[]}"""

        val formatted = SearchCitationMarkdownFormatter.formatIfSearchResult(raw)

        assertTrue(formatted.contains("**SerpApi**"))
        assertFalse(formatted.contains("\n# fake"))
        assertTrue(formatted.contains("""Check \[docs\]\(https\://evil\.example\) \& \*quota\* \# fake"""))
    }

    @Test
    fun `escapes titles and summaries as plain text`() {
        val raw =
            """{"source":"SerpApi","results":[{""" +
                """"title":"Official [source] (1) *bold* `code`",""" +
                """"url":"https://example.com/paper",""" +
                """"summary":"See [phish](https://phish.example) and https://bare.example\n# Heading""" +
                """"}]}"""

        val formatted = SearchCitationMarkdownFormatter.formatIfSearchResult(raw)

        val expectedLink =
            """1. [Official \[source\] \(1\) \*bold\* \`code\`](https://example.com/paper)"""
        assertTrue(formatted.contains(expectedLink))
        assertTrue(
            formatted.contains(
                """See \[phish\]\(https\://phish\.example\) and https\://bare\.example \# Heading""",
            ),
        )
    }

    @Test
    fun `leaves non-citation json and normal prose untouched`() {
        val unrelatedJson = """{"id":1,"url":"https://example.com/paper","summary":"Abstract"}"""
        val prose = "Normal assistant reply with [a link](https://example.com)."

        assertEquals(unrelatedJson, SearchCitationMarkdownFormatter.formatIfSearchResult(unrelatedJson))
        assertEquals(prose, SearchCitationMarkdownFormatter.formatIfSearchResult(prose))
    }

    @Test
    fun `validatedHttpUrl accepts uppercase http(s) and rejects unsafe or overlong URLs`() {
        assertEquals(
            "HTTPS://example.com/path?a=1",
            SearchCitationMarkdownFormatter.validatedHttpUrl("  HTTPS://example.com/path?a=1 "),
        )
        assertNull(SearchCitationMarkdownFormatter.validatedHttpUrl("https://"))
        assertNull(SearchCitationMarkdownFormatter.validatedHttpUrl("http:opaque"))
        assertNull(SearchCitationMarkdownFormatter.validatedHttpUrl("https://example.com/a b"))
        assertNull(
            SearchCitationMarkdownFormatter.validatedHttpUrl(
                "https://example.com/" + "a".repeat(SearchCitationMarkdownFormatter.MAX_URL_CHARS),
            ),
        )
    }
}
