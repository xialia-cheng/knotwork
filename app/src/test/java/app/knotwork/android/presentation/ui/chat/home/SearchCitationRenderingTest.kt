package app.knotwork.android.presentation.ui.chat.home

import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.knotwork.android.domain.text.SearchCitationMarkdownFormatter
import app.knotwork.design.components.chat.ChatContent
import app.knotwork.design.components.chat.ChatMessage
import app.knotwork.design.components.chat.ChatMetadata
import app.knotwork.design.components.chat.ChatRole
import app.knotwork.design.components.knotworkMarkdownColor
import app.knotwork.design.components.knotworkMarkdownComponents
import app.knotwork.design.components.knotworkMarkdownTypography
import app.knotwork.design.theme.KnotworkTheme
import com.mikepenz.markdown.m3.Markdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Verifies how Android's Compose Markdown renderer (`com.mikepenz.markdown.m3.Markdown` with
 * [knotworkMarkdownComponents]) resolves links for SearchCitationMarkdownFormatter output inside
 * [ChatMessage], inspecting actual rendered [LinkAnnotation.Url] targets and [UriHandler] opens.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h760dp-xhdpi")
class SearchCitationRenderingTest {

    @get:Rule
    val rule = createComposeRule()

    private fun renderInChatBubble(source: String, openedUrls: MutableList<String>, waitForText: String) {
        val uriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                openedUrls += uri
            }
        }
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                KnotworkTheme(darkTheme = false) {
                    ChatMessage(
                        role = ChatRole.Assistant,
                        content = ChatContent.Markdown(source),
                        metadata = ChatMetadata(timestamp = "09:50"),
                        markdownRenderer = { md ->
                            Markdown(
                                content = md,
                                typography = knotworkMarkdownTypography(),
                                colors = knotworkMarkdownColor(),
                                components = knotworkMarkdownComponents(),
                            )
                        },
                    )
                }
            }
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            renderedPlainTexts().contains(waitForText)
        }
        rule.waitForIdle()
    }

    private fun renderedLinks(): List<Pair<String, String>> =
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .flatMap { node ->
                node.config[SemanticsProperties.Text].flatMap { text ->
                    text.getLinkAnnotations(0, text.length).mapNotNull { range ->
                        val url = (range.item as? LinkAnnotation.Url)?.url ?: return@mapNotNull null
                        text.text.substring(range.start, range.end) to url
                    }
                }
            }

    private fun renderedPlainTexts(): String =
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .flatMap { it.config[SemanticsProperties.Text] }
            .joinToString("\n") { it.text }

    @Test
    fun `repro raw citation json without formatting causes autolink to swallow trailing JSON`() {
        val rawRepro =
            """{"source":"SerpApi","results":[{"title":"Official source","url":"https://example.com/paper","summary":"Abstract"}]}"""
        renderInChatBubble(rawRepro, mutableListOf(), waitForText = "Official source")

        val links = renderedLinks()
        assertTrue(links.any { (_, url) -> url.contains("\"summary\"") })
    }

    @Test
    fun `formatted citation renders exact standalone URL and opens exact URI when tapped`() {
        val rawRepro =
            """{"source":"SerpApi","results":[{"title":"Official source","url":"https://example.com/paper","summary":"Abstract"}]}"""
        val formatted = SearchCitationMarkdownFormatter.formatIfSearchResult(rawRepro)
        val openedUrls = mutableListOf<String>()
        renderInChatBubble(formatted, openedUrls, waitForText = "Official source")

        val links = renderedLinks()
        assertEquals(listOf("Official source" to "https://example.com/paper"), links)

        val interaction = rule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().let { nodes ->
            val targetNode = nodes.first { node ->
                node.config[SemanticsProperties.Text].any { text ->
                    text.getLinkAnnotations(0, text.length).isNotEmpty()
                }
            }
            val textEntry = targetNode.config[SemanticsProperties.Text].first {
                it.getLinkAnnotations(0, it.length).isNotEmpty()
            }
            val linkRange = textEntry.getLinkAnnotations(0, textEntry.length).first()
            targetNode to linkRange
        }
        val layoutResults = mutableListOf<TextLayoutResult>()
        rule.onNode(
            SemanticsMatcher("node with Official source link") { it.id == interaction.first.id },
            useUnmergedTree = true,
        ).apply {
            performClick() // ensures semantic tree is settled before layout fetch
        }
        val nodeInteraction = rule.onNode(
            SemanticsMatcher("link node") { it.id == interaction.first.id },
            useUnmergedTree = true,
        )
        nodeInteraction.configActionGetLayout(layoutResults)
        val layout = layoutResults.first()
        val box = layout.getBoundingBox(interaction.second.start)
        nodeInteraction.performTouchInput { click(box.center) }
        rule.waitForIdle()

        assertEquals(listOf("https://example.com/paper"), openedUrls)
    }

    @Test
    fun `formatted citations preserve query params and parentheses while dropping invalid and duplicate URLs`() {
        val urlWithParams = "https://example.com/search?q=a+b&page=2#sec-1"
        val urlWithParens = "https://en.wikipedia.org/wiki/Knot_(mathematics)?foo=(bar)"
        val unbalancedParen = "https://example.com/item_(1?tab=2"
        val raw =
            """{"source":"SerpApi","results":[""" +
                """{"title":"Query [1]","url":"$urlWithParams",""" +
                """"summary":"With *params* & [phish](https://evil.example)"},""" +
                """{"title":"Wiki (2)","url":"$urlWithParens","summary":"Parens test https://bare.evil.example"},""" +
                """{"title":"Edge","url":"$unbalancedParen","summary":"Line1\n# Heading"},""" +
                """{"title":"BadJS","url":"javascript:alert(1)","summary":"drop"},""" +
                """{"title":"Duplicate","url":"$urlWithParams","summary":"duplicate"}""" +
                """]}"""

        val formatted = SearchCitationMarkdownFormatter.formatIfSearchResult(raw)
        renderInChatBubble(formatted, mutableListOf(), waitForText = "Edge")

        val links = renderedLinks()
        assertEquals(
            listOf(
                "Query [1]" to urlWithParams,
                "Wiki (2)" to urlWithParens,
                "Edge" to "https://example.com/item_%281?tab=2",
            ),
            links,
        )
        val renderedText = renderedPlainTexts()
        assertTrue(renderedText.contains("With *params* & [phish](https://evil.example)"))
        assertTrue(renderedText.contains("Line1 # Heading"))
        assertTrue(renderedText.contains(unbalancedParen))
        assertFalse(links.any { (_, url) -> url.contains("evil.example") || url.startsWith("javascript:") })
    }

    @Test
    fun `empty results and all-invalid URLs render zero clickable links`() {
        val rawEmpty = """{"source":"SerpApi","results":[]}"""
        renderInChatBubble(
            SearchCitationMarkdownFormatter.formatIfSearchResult(rawEmpty),
            mutableListOf(),
            waitForText = "No results found.",
        )

        assertEquals(emptyList<Pair<String, String>>(), renderedLinks())
        assertTrue(renderedPlainTexts().contains("No results found."))
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.configActionGetLayout(
        results: MutableList<TextLayoutResult>,
    ) {
        val action = fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        action.action?.invoke(results)
    }
}
