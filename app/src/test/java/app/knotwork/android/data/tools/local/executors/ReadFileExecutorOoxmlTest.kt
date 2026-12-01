package app.knotwork.android.data.tools.local.executors

import app.knotwork.android.domain.models.WorkspaceError
import app.knotwork.android.domain.models.WorkspaceFile
import app.knotwork.android.domain.models.WorkspaceResult
import app.knotwork.android.domain.repositories.ToolSettings
import app.knotwork.android.domain.services.AgentWorkspace
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Integration tests verifying [ReadFileExecutor] falls back to [OoxmlTextExtractor]
 * on [WorkspaceError.NotAText] for `.docx`/`.xlsx`/`.pptx` while preserving byte-offset
 * paging, size caps, binary refusals, and corrupt-file error handling.
 */
class ReadFileExecutorOoxmlTest {

    private lateinit var workspace: AgentWorkspace
    private lateinit var settings: ToolSettings
    private lateinit var executor: ReadFileExecutor

    @Before
    fun setup() {
        workspace = mockk()
        settings = mockk()
        every { settings.workspaceReadTokenBudget } returns flowOf(6000)
        executor = ReadFileExecutor(workspace, settings)
    }

    @Test
    fun `given docx when readText returns NotAText then extracts text and supports byte offset paging`() = runTest {
        val longBody = "Alpha-".repeat(80) + "OMEGA"
        val docxBytes = buildDocx(longBody)
        coEvery { workspace.readText("docs/spec.docx") } returns WorkspaceResult.Failure(WorkspaceError.NotAText)
        coEvery { workspace.resolve("docs/spec.docx") } returns WorkspaceResult.Success(
            WorkspaceFile(
                relativePath = "docs/spec.docx",
                sizeBytes = docxBytes.size.toLong(),
                lastModified = 0L,
                isDirectory = false,
                isText = false,
            ),
        )
        coEvery { workspace.exportTo("docs/spec.docx", any()) } answers {
            secondArg<OutputStream>().write(docxBytes)
            WorkspaceResult.Success(Unit)
        }

        val page1 = executor.execute("""{"path":"docs/spec.docx","limit":120}""")
        assertTrue("Expected truncated marker in page1: $page1", page1.contains("use offset 120 to continue"))

        val page2 = executor.execute("""{"path":"docs/spec.docx","offset":120,"limit":500}""")
        assertTrue("Expected tail in page2: $page2", page2.contains("OMEGA"))
    }

    @Test
    fun `given empty docx body then returns empty document sentinel`() = runTest {
        val docxBytes = buildDocx("")
        coEvery { workspace.readText("empty.docx") } returns WorkspaceResult.Failure(WorkspaceError.NotAText)
        coEvery { workspace.resolve("empty.docx") } returns WorkspaceResult.Success(
            WorkspaceFile("empty.docx", docxBytes.size.toLong(), 0L, isDirectory = false, isText = false),
        )
        coEvery { workspace.exportTo("empty.docx", any()) } answers {
            secondArg<OutputStream>().write(docxBytes)
            WorkspaceResult.Success(Unit)
        }

        val result = executor.execute("""{"path":"empty.docx"}""")
        assertEquals("(empty document)", result)
    }

    @Test
    fun `given non-ooxml binary file then does not export and keeps binary refusal`() = runTest {
        coEvery { workspace.readText("photo.png") } returns WorkspaceResult.Failure(WorkspaceError.NotAText)

        val result = executor.execute("""{"path":"photo.png"}""")
        assertTrue(result.startsWith("Error:"))
        coVerify(exactly = 0) { workspace.exportTo(any(), any()) }
    }

    @Test
    fun `given oversized docx file then refuses before calling exportTo`() = runTest {
        coEvery { workspace.readText("huge.docx") } returns WorkspaceResult.Failure(WorkspaceError.NotAText)
        coEvery { workspace.resolve("huge.docx") } returns WorkspaceResult.Success(
            WorkspaceFile(
                relativePath = "huge.docx",
                sizeBytes = OoxmlTextExtractor.MAX_COMPRESSED_BYTES + 1L,
                lastModified = 0L,
                isDirectory = false,
                isText = false,
            ),
        )

        val result = executor.execute("""{"path":"huge.docx"}""")
        assertTrue(result.startsWith("Error:"))
        coVerify(exactly = 0) { workspace.exportTo(any(), any()) }
    }

    @Test
    fun `given corrupt pptx bytes then surfaces readable error without throwing`() = runTest {
        val corruptBytes = "not-a-zip".toByteArray(StandardCharsets.UTF_8)
        coEvery { workspace.readText("broken.pptx") } returns WorkspaceResult.Failure(WorkspaceError.NotAText)
        coEvery { workspace.resolve("broken.pptx") } returns WorkspaceResult.Success(
            WorkspaceFile("broken.pptx", corruptBytes.size.toLong(), 0L, isDirectory = false, isText = false),
        )
        coEvery { workspace.exportTo("broken.pptx", any()) } answers {
            secondArg<OutputStream>().write(corruptBytes)
            WorkspaceResult.Success(Unit)
        }

        val result = executor.execute("""{"path":"broken.pptx"}""")
        assertTrue(result.contains("unable to extract text"))
    }

    private fun buildDocx(text: String): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("word/document.xml"))
            val xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body><w:p><w:r><w:t>$text</w:t></w:r></w:p></w:body>
                </w:document>
            """.trimIndent()
            zos.write(xml.toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }
}
