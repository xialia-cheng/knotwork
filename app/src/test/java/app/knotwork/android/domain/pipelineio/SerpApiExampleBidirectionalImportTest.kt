package app.knotwork.android.domain.pipelineio

import app.knotwork.android.domain.constants.WebSearchTool
import app.knotwork.android.domain.models.NodeContextConfig
import app.knotwork.android.domain.models.NodeType
import app.knotwork.android.domain.models.PipelineImportOutcome
import app.knotwork.android.domain.models.PipelinePresetImportOutcome
import app.knotwork.android.presentation.ui.pipeline.editor.config.NodeConfigCodec
import app.knotwork.design.components.pipelineeditor.ToolConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies bidirectional import/export parity for `docs/examples/serpapi-web-search.json` and
 * compatibility with legacy flat TOOL/OUTPUT pipeline documents.
 */
class SerpApiExampleBidirectionalImportTest {

    @Test
    fun `example serpapi pipeline imports cleanly validates and round-trips through Android serializer`() {
        val raw = repoFile("docs/examples/serpapi-web-search.json").readText()
        val parsedOutcome = PipelineJsonSerializer.parse(raw)
        assertTrue("Expected Success, got $parsedOutcome", parsedOutcome is PipelineImportOutcome.Success)
        val success = parsedOutcome as PipelineImportOutcome.Success
        assertEquals(emptyList<String>(), success.droppedFields)

        val graph = success.graph
        assertEquals("serpapi_web_search", graph.id)
        assertEquals(emptyList<Any>(), graph.validate())
        assertEquals(listOf(NodeType.INPUT, NodeType.TOOL, NodeType.OUTPUT), graph.nodes.map { it.type })

        val toolNode = graph.nodes.single { it.type == NodeType.TOOL }
        assertEquals(WebSearchTool.TOOL_NAME, toolNode.toolName)
        assertEquals(true, toolNode.alwaysConfirm)

        val outputNode = graph.nodes.single { it.type == NodeType.OUTPUT }
        assertNull(outputNode.systemPrompt)

        val decodedTool = NodeConfigCodec.decode(toolNode) as ToolConfig
        assertEquals(WebSearchTool.TOOL_NAME, decodedTool.toolId)
        assertEquals(true, decodedTool.alwaysConfirm)
        val reapplied = graph.copy(
            nodes = graph.nodes.map { node ->
                NodeConfigCodec.apply(node, NodeConfigCodec.decode(node))
            },
        )
        val reSerialized = PipelineJsonSerializer.serialize(reapplied)
        val roundTripped = PipelineJsonSerializer.parse(reSerialized) as PipelineImportOutcome.Success
        assertEquals(emptyList<String>(), roundTripped.droppedFields)
        assertEquals(reapplied.id, roundTripped.graph.id)
        assertEquals(
            WebSearchTool.TOOL_NAME,
            roundTripped.graph.nodes.single { it.type == NodeType.TOOL }.toolName,
        )
        assertEquals(
            true,
            roundTripped.graph.nodes.single { it.type == NodeType.TOOL }.alwaysConfirm,
        )
        assertNull(roundTripped.graph.nodes.single { it.type == NodeType.OUTPUT }.systemPrompt)
    }

    @Test
    fun `example serpapi pipeline also parses as a user preset and browser editor lists serpapi tool`() {
        val raw = repoFile("docs/examples/serpapi-web-search.json").readText()
        val presetOutcome = PipelinePresetJsonSerializer.parse(raw, isBundled = false)
        assertTrue(
            "Expected Preset Success, got $presetOutcome",
            presetOutcome is PipelinePresetImportOutcome.Success,
        )
        val editorHtml = repoFile("pipeline-editor.html").readText()
        assertTrue(editorHtml.contains("""{ id: "serpapi_web_search","""))
        assertTrue(editorHtml.contains("""{ id: "search_tool","""))
    }

    @Test
    fun `legacy flat-only search_tool and serpapi_web_search documents import and preserve contracts`() {
        val legacyFlatJson = """
            {
              "schemaVersion": 1,
              "id": "legacy-flat-search",
              "name": "Legacy Search",
              "updatedAt": 1700000000000,
              "nodes": [
                {
                  "id": "n1",
                  "type": "INPUT",
                  "position": {"x": 0, "y": 0},
                  "label": "Input",
                  "config": {}
                },
                {
                  "id": "n2",
                  "type": "TOOL",
                  "position": {"x": 200, "y": 0},
                  "label": "Wiki",
                  "config": {"toolName": "search_tool"}
                },
                {
                  "id": "n3",
                  "type": "OUTPUT",
                  "position": {"x": 400, "y": 0},
                  "label": "Output",
                  "config": {}
                }
              ],
              "connections": [
                {"id": "c1", "fromNodeId": "n1", "toNodeId": "n2"},
                {"id": "c2", "fromNodeId": "n2", "toNodeId": "n3"}
              ]
            }
        """.trimIndent()

        val outcome = PipelineJsonSerializer.parse(legacyFlatJson) as PipelineImportOutcome.Success
        assertEquals(emptyList<String>(), outcome.droppedFields)
        val wikiTool = outcome.graph.nodes.single { it.type == NodeType.TOOL }
        assertEquals("search_tool", wikiTool.toolName)
        assertNull(wikiTool.alwaysConfirm)
        assertEquals(NodeContextConfig.defaultForType(NodeType.TOOL), wikiTool.contextConfig)
        assertEquals("search_tool", (NodeConfigCodec.decode(wikiTool) as ToolConfig).toolId)

        val flatSerpApiJson = JSONObject(legacyFlatJson).apply {
            put("id", "legacy-flat-serpapi")
            getJSONArray("nodes").getJSONObject(1).getJSONObject("config")
                .put("toolName", WebSearchTool.TOOL_NAME)
                .put("alwaysConfirm", true)
        }.toString()
        val serpOutcome = PipelineJsonSerializer.parse(flatSerpApiJson) as PipelineImportOutcome.Success
        val serpTool = serpOutcome.graph.nodes.single { it.type == NodeType.TOOL }
        assertEquals(WebSearchTool.TOOL_NAME, serpTool.toolName)
        assertEquals(true, serpTool.alwaysConfirm)
        assertEquals(true, (NodeConfigCodec.decode(serpTool) as ToolConfig).alwaysConfirm)
    }

    private fun repoFile(relativePath: String): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            val candidate = File(dir, relativePath)
            if (candidate.exists()) return candidate
            dir = dir.parentFile
        }
        error("$relativePath not found walking up from ${System.getProperty("user.dir")}")
    }
}
