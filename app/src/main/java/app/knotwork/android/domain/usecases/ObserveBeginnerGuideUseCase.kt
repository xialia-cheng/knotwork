package app.knotwork.android.domain.usecases

import app.knotwork.android.domain.engine.AutoProvider
import app.knotwork.android.domain.models.BeginnerGuideStatus
import app.knotwork.android.domain.models.ToolSource
import app.knotwork.android.domain.repositories.ApiKeyRepository
import app.knotwork.android.domain.repositories.AppStateSettings
import app.knotwork.android.domain.repositories.ChatRepository
import app.knotwork.android.domain.repositories.LocalModelRepository
import app.knotwork.android.domain.repositories.PipelineRepository
import app.knotwork.android.domain.repositories.ToolRepository
import app.knotwork.android.domain.repositories.WebSearchAvailability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/**
 * Observes the live completion status of the four beginner setup milestones
 * (model/API key, custom pipeline, web search/MCP tools, and first chat)
 * alongside whether the user dismissed the checklist card.
 */
class ObserveBeginnerGuideUseCase @Inject constructor(
    private val localModelRepository: LocalModelRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val pipelineRepository: PipelineRepository,
    private val toolRepository: ToolRepository,
    private val chatRepository: ChatRepository,
    private val appStateSettings: AppStateSettings,
) {
    /** Emits updated [BeginnerGuideStatus] whenever any underlying setup signal changes. */
    operator fun invoke(): Flow<BeginnerGuideStatus> {
        val anyCloudKey = combine(
            AutoProvider.ORDER.map { provider -> apiKeyRepository.getApiKey(provider) },
        ) { keys -> keys.any { !it.isNullOrBlank() } }

        val hasToolOrSearch = flow {
            val ready = try {
                toolRepository.webSearchAvailability() == WebSearchAvailability.READY ||
                    toolRepository.getAvailableTools().any { it.source == ToolSource.MCP }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            emit(ready)
        }

        return combine(
            combine(localModelRepository.getAllModels(), anyCloudKey) { models, hasKey ->
                models.isNotEmpty() || hasKey
            },
            pipelineRepository.getAllPipelines(),
            hasToolOrSearch,
            chatRepository.getSessionsFlow(includeArchived = true),
            appStateSettings.hasDismissedBeginnerChecklist,
        ) { hasModelOrKey, pipelines, hasTools, sessions, dismissed ->
            BeginnerGuideStatus(
                hasModelOrApiKey = hasModelOrKey,
                hasCustomPipeline = pipelines.size > 1,
                hasToolOrSearch = hasTools,
                hasStartedChat = sessions.isNotEmpty(),
                dismissed = dismissed,
            )
        }
    }
}
