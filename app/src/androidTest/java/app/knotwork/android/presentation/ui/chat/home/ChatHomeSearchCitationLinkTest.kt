package app.knotwork.android.presentation.ui.chat.home

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import app.knotwork.android.domain.text.SearchCitationMarkdownFormatter
import app.knotwork.design.components.chat.ChatContent
import app.knotwork.design.components.chat.ChatMetadata
import app.knotwork.design.components.chat.ChatRole
import app.knotwork.design.screens.chat.ChatHomeMessageRow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Instrumented check on real Android graphics/UI that formatted SerpApi search citations inside
 * [ChatHomeScreen] expose clickable standalone link destinations without swallowing trailing JSON
 * tokens, query strings, or parentheses.
 */
class ChatHomeSearchCitationLinkTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun formattedSerpApiCitations_exposeExactDestinationUrls_whenTappedInChatHome() {
        val rawCitations =
            """{"source":"SerpApi","results":[""" +
                """{"title":"Official source","url":"https://example.com/paper","summary":"Abstract"},""" +
                """{"title":"Knot theory",""" +
                """"url":"https://en.wikipedia.org/wiki/Knot_(mathematics)?q=a+b","summary":"Parens"},""" +
                """{"title":"Edge parens","url":"https://example.com/item_(1?tab=2","summary":"Unmatched"}""" +
                """]}"""
        val markdown = SearchCitationMarkdownFormatter.formatIfSearchResult(rawCitations)
        val row = ChatHomeMessageRow(
            id = "a-serp",
            role = ChatRole.Assistant,
            content = ChatContent.Markdown(markdown),
            metadata = ChatMetadata(timestamp = "09:50"),
        )
        val (viewModel, _) = mockChatHomeViewModel(initialMessages = listOf(row))
        val openedUrls = mutableListOf<String>()
        val uriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                openedUrls += uri
            }
        }

        composeTestRule.setContent {
            CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                MaterialTheme { ChatHomeScreen(viewModel = viewModel) }
            }
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodes(hasText("Edge parens", substring = true), useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()

        val nodesWithLinks = composeTestRule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().filter { node ->
            node.config[SemanticsProperties.Text].any { text ->
                text.getLinkAnnotations(0, text.length).isNotEmpty()
            }
        }
        val links = nodesWithLinks.flatMap { node ->
            node.config[SemanticsProperties.Text].flatMap { text ->
                text.getLinkAnnotations(0, text.length).mapNotNull { range ->
                    val url = (range.item as? LinkAnnotation.Url)?.url ?: return@mapNotNull null
                    Triple(node.id, range, url)
                }
            }
        }
        assertEquals(
            listOf(
                "https://example.com/paper",
                "https://en.wikipedia.org/wiki/Knot_(mathematics)?q=a+b",
                "https://example.com/item_%281?tab=2",
            ),
            links.map { it.third },
        )

        val first = links.first()
        val nodeInteraction = composeTestRule.onNode(
            SemanticsMatcher("first citation node") { it.id == first.first },
            useUnmergedTree = true,
        )
        val layouts = mutableListOf<TextLayoutResult>()
        nodeInteraction.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val center = layouts.first().getBoundingBox(first.second.start).center
        nodeInteraction.performTouchInput { click(center) }
        composeTestRule.waitForIdle()

        assertEquals(listOf("https://example.com/paper"), openedUrls)
    }
}
