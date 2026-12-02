package app.knotwork.design.components.pipelineeditor

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.knotwork.design.R

/**
 * Returns the localized badge/dropdown label for this [NodeType].
 *
 * English resources match the canonical uppercase token names to keep existing
 * visual baselines stable, while translated locales render human-readable names.
 */
@Composable
fun NodeType.localizedBadgeLabel(): String = when (this) {
    NodeType.INPUT -> stringResource(R.string.knotwork_node_type_badge_input)
    NodeType.OUTPUT -> stringResource(R.string.knotwork_node_type_badge_output)
    NodeType.LITE_RT -> stringResource(R.string.knotwork_node_type_badge_lite_rt)
    NodeType.CLOUD -> stringResource(R.string.knotwork_node_type_badge_cloud)
    NodeType.INTENT_ROUTER -> stringResource(R.string.knotwork_node_type_badge_intent_router)
    NodeType.IF_CONDITION -> stringResource(R.string.knotwork_node_type_badge_if_condition)
    NodeType.CLARIFICATION -> stringResource(R.string.knotwork_node_type_badge_clarification)
    NodeType.TOOL -> stringResource(R.string.knotwork_node_type_badge_tool)
    NodeType.DECOMPOSITION -> stringResource(R.string.knotwork_node_type_badge_decomposition)
    NodeType.QUEUE_PROCESSOR -> stringResource(R.string.knotwork_node_type_badge_queue_processor)
    NodeType.EVALUATION -> stringResource(R.string.knotwork_node_type_badge_evaluation)
    NodeType.SUMMARY -> stringResource(R.string.knotwork_node_type_badge_summary)
    NodeType.PIPELINE -> stringResource(R.string.knotwork_node_type_badge_pipeline)
    NodeType.SKILL -> stringResource(R.string.knotwork_node_type_badge_skill)
}
