package app.knotwork.android.domain.models

/**
 * Live completion snapshot of the in-app beginner setup checklist.
 *
 * @property hasModelOrApiKey `true` once at least one local model or cloud API key is configured.
 * @property hasCustomPipeline `true` once the user has more than the single default pipeline.
 * @property hasToolOrSearch `true` once SerpApi web search is ready or an MCP tool is connected.
 * @property hasStartedChat `true` once at least one chat session exists.
 * @property dismissed `true` if the user explicitly dismissed the checklist card.
 */
data class BeginnerGuideStatus(
    val hasModelOrApiKey: Boolean = false,
    val hasCustomPipeline: Boolean = false,
    val hasToolOrSearch: Boolean = false,
    val hasStartedChat: Boolean = false,
    val dismissed: Boolean = false,
) {
    /** Number of completed checklist milestones (`0..4`). */
    val completedCount: Int
        get() = listOf(hasModelOrApiKey, hasCustomPipeline, hasToolOrSearch, hasStartedChat).count { it }

    /** Total number of checklist milestones. */
    val totalCount: Int
        get() = TOTAL_STEPS

    private companion object {
        const val TOTAL_STEPS = 4
    }
}
