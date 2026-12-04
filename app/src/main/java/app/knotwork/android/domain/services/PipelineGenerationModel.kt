package app.knotwork.android.domain.services

import app.knotwork.android.domain.engine.LlmInferenceEngine
import app.knotwork.android.domain.engine.NodeInference
import app.knotwork.android.domain.engine.structured.CloudStructuredInferenceClientFactory
import app.knotwork.android.domain.engine.structured.EngineStructuredInferenceClient
import app.knotwork.android.domain.engine.structured.StructuredInferenceClient
import app.knotwork.android.domain.models.CloudProvider
import app.knotwork.android.domain.models.Result
import app.knotwork.android.domain.repositories.LocalModelRepository
import app.knotwork.android.domain.usecases.LoadModelUseCase
import javax.inject.Inject

/** The engine explicitly selected for a generation attempt. */
sealed interface PipelineModelSelection {
    /**
     * The active on-device model captured when the choice was offered.
     *
     * @property path Absolute path to the selected local model.
     */
    data class OnDevice(val path: String) : PipelineModelSelection

    /**
     * A configured provider reached through the app's existing cloud client.
     *
     * @property provider The provider selected for inference.
     */
    data class Cloud(val provider: CloudProvider) : PipelineModelSelection
}

/** Opens the inference client for a draft and all its repairs. */
interface PipelineGenerationModel {
    /** Resolves [selection] without switching to another engine on failure. */
    suspend fun open(selection: PipelineModelSelection): StructuredInferenceClient
}

/** Routes draft generation through the existing local and cloud structured clients. */
class ConfiguredPipelineGenerationModel @Inject constructor(
    private val cloudClients: CloudStructuredInferenceClientFactory,
    private val localModels: LocalModelRepository,
    private val loadModel: LoadModelUseCase,
    private val localEngine: LlmInferenceEngine,
) : PipelineGenerationModel {

    override suspend fun open(selection: PipelineModelSelection): StructuredInferenceClient = when (selection) {
        is PipelineModelSelection.OnDevice -> openLocal(selection.path)
        is PipelineModelSelection.Cloud -> cloudClients.create(selection.provider, onToken = {})
            ?: throw PipelineGenerationUnavailableException(selection)
    }

    private suspend fun openLocal(path: String): StructuredInferenceClient {
        if (localModels.getActiveModel()?.path != path || loadModel(path) is Result.Error) {
            throw PipelineGenerationUnavailableException(PipelineModelSelection.OnDevice(path))
        }
        val inference = object : NodeInference by NodeInference.Unrecorded {
            override fun local(
                engine: LlmInferenceEngine,
                prompt: String,
                imagePath: String?,
                repairTemperature: Float?,
            ) = NodeInference.Unrecorded.localForModel(engine, prompt, imagePath, repairTemperature, path)
        }
        return EngineStructuredInferenceClient(localEngine, inference)
    }
}

/**
 * The chosen generation engine could not be prepared.
 *
 * @property selection The engine the user chose for this attempt.
 */
class PipelineGenerationUnavailableException(val selection: PipelineModelSelection) : IllegalStateException()
