package app.knotwork.android.domain.services

import app.knotwork.android.domain.engine.LlmInferenceEngine
import app.knotwork.android.domain.engine.structured.CloudStructuredInferenceClientFactory
import app.knotwork.android.domain.engine.structured.StructuredInferenceClient
import app.knotwork.android.domain.models.CloudProvider
import app.knotwork.android.domain.models.LocalModel
import app.knotwork.android.domain.models.Result
import app.knotwork.android.domain.repositories.LocalModelRepository
import app.knotwork.android.domain.usecases.LoadModelUseCase
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks each selectable client path without network or model files. */
class PipelineGenerationModelTest {

    @Test
    fun `every configured cloud choice routes to the selected provider`() = runTest {
        for (provider in CloudProvider.entries) {
            val factory = RecordingStructuredFactory(reply = "the draft")
            val model = ConfiguredPipelineGenerationModel(factory, mockk(), mockk(), mockk())

            val reply = model.open(PipelineModelSelection.Cloud(provider)).infer("the prompt", null)

            assertEquals("the draft", reply)
            assertEquals(provider, factory.provider)
            assertEquals("the prompt", factory.prompt)
        }
    }

    @Test
    fun `unavailable cloud selection is reported without trying another provider`() = runTest {
        val factory = RecordingStructuredFactory(reply = null)
        val model = ConfiguredPipelineGenerationModel(factory, mockk(), mockk(), mockk())
        val chosen = PipelineModelSelection.Cloud(CloudProvider.QWEN)

        val error = runCatching { model.open(chosen) }.exceptionOrNull()

        assertTrue(error is PipelineGenerationUnavailableException)
        assertEquals(chosen, (error as PipelineGenerationUnavailableException).selection)
        assertEquals(CloudProvider.QWEN, factory.provider)
    }

    @Test
    fun `local selection uses the chosen path without creating a cloud client`() = runTest {
        val path = "/models/fixture.litertlm"
        val factory = RecordingStructuredFactory(reply = null)
        val repository = mockk<LocalModelRepository> {
            coEvery { getActiveModel() } returns LocalModel(name = "Active", path = path, size = 10L, isActive = true)
        }
        val load = mockk<LoadModelUseCase>()
        coEvery { load(path) } returns Result.Success(Unit)
        val engine = mockk<LlmInferenceEngine> {
            every { generateResponseStream("draft", null, null, path) } returns flowOf("local ", "reply")
        }
        val model = ConfiguredPipelineGenerationModel(factory, repository, load, engine)

        assertEquals("local reply", model.open(PipelineModelSelection.OnDevice(path)).infer("draft", null))
        assertEquals(null, factory.provider)
        verify(exactly = 1) { engine.generateResponseStream("draft", null, null, path) }
    }

    /** A factory that records the call and returns a scripted client, or `null`. */
    private class RecordingStructuredFactory(private val reply: String?) : CloudStructuredInferenceClientFactory {
        var provider: CloudProvider? = null
        var prompt: String? = null

        override suspend fun create(
            provider: CloudProvider,
            onToken: suspend (String) -> Unit,
        ): StructuredInferenceClient? {
            this.provider = provider
            if (reply == null) return null
            return object : StructuredInferenceClient {
                override suspend fun infer(prompt: String, temperature: Float?): String {
                    this@RecordingStructuredFactory.prompt = prompt
                    return reply
                }
            }
        }
    }
}
