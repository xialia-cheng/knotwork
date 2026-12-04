package app.knotwork.android.presentation.ui.orchestrator

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.knotwork.android.R
import app.knotwork.android.domain.constants.WebSearchTool
import app.knotwork.android.domain.models.LocalModel
import app.knotwork.android.domain.models.NodeType
import app.knotwork.android.domain.models.PipelineGraph
import app.knotwork.android.domain.services.PipelineGenerationMode
import app.knotwork.android.domain.services.PipelineModelSelection
import app.knotwork.android.domain.usecases.PipelineDraftOptions
import app.knotwork.design.components.text.Text

/** A generation engine and the model identifier shown in the picker. */
data class PipelineModelChoice(val selection: PipelineModelSelection, val label: String)

/** Uses the same configured devices and providers as the node editor. */
internal fun modelChoices(local: List<LocalModel>, providers: ProviderAvailability): List<PipelineModelChoice> =
    listOfNotNull(
        local.firstOrNull {
            it.isActive
        }?.let { PipelineModelChoice(PipelineModelSelection.OnDevice(it.path), it.name) },
    ) +
        providers.models.map { (provider, model) ->
            PipelineModelChoice(PipelineModelSelection.Cloud(provider), "${provider.id} · $model")
        }

/** Shows separate choices for generating a draft and executing its search template. */
@Composable
internal fun PipelineDraftOptionsContent(
    state: PipelineGenerationUiState,
    enabled: Boolean,
    onOptionsChange: (PipelineDraftOptions) -> Unit,
) {
    val options = state.options
    val generator = state.choices.firstOrNull { it.selection == options?.generator }
    DraftPicker(
        label = stringResource(R.string.orchestrator_generate_model),
        selected = generator?.label ?: stringResource(R.string.orchestrator_generate_choose_model),
        options = state.choices,
        enabled = enabled,
        optionLabel = { it.label },
    ) { choice ->
        val current = options ?: PipelineDraftOptions(choice.selection)
        val runtime = if (current.runtimeModel == current.generator) choice.selection else current.runtimeModel
        onOptionsChange(current.copy(generator = choice.selection, runtimeModel = runtime))
    }
    if (state.choices.isEmpty()) Text(stringResource(R.string.orchestrator_generate_no_models))
    if (options == null || generator == null) return
    val notice = if (options.generator is PipelineModelSelection.OnDevice) {
        stringResource(R.string.orchestrator_generate_local_notice)
    } else {
        stringResource(R.string.orchestrator_generate_network_notice, generator.label)
    }
    Text(notice)
    DraftPicker(
        label = stringResource(R.string.orchestrator_generate_mode),
        selected = stringResource(options.mode.labelRes),
        options = PipelineGenerationMode.entries,
        enabled = enabled,
        optionLabel = { stringResource(it.labelRes) },
    ) { onOptionsChange(options.copy(mode = it)) }
    if (options.mode != PipelineGenerationMode.GENERAL) {
        val runtime = state.choices.firstOrNull { it.selection == options.runtimeModel }
        DraftPicker(
            label = stringResource(R.string.orchestrator_generate_run_model),
            selected = runtime?.label.orEmpty(),
            options = state.choices,
            enabled = enabled,
            optionLabel = { it.label },
        ) { onOptionsChange(options.copy(runtimeModel = it.selection)) }
    }
}

/** Renders the dependencies from validated nodes rather than the model's prose. */
@Composable
internal fun PipelineDraftDependencies(graph: PipelineGraph) {
    val tools = graph.nodes.filter { it.type == NodeType.TOOL }.mapNotNull { it.toolName }.distinct()
    if (tools.isEmpty()) {
        Text(stringResource(R.string.orchestrator_generate_no_tools))
        return
    }
    Text(stringResource(R.string.orchestrator_generate_tools, tools.joinToString()))
    val research = graph.nodes.firstOrNull { it.id == "report" && it.contextConfig.toolResults }
    if (WebSearchTool.TOOL_NAME in tools && research != null) {
        Text(stringResource(R.string.orchestrator_generate_search_context))
    }
}

private val PipelineGenerationMode.labelRes: Int
    @StringRes get() = when (this) {
        PipelineGenerationMode.GENERAL -> R.string.orchestrator_generate_mode_general
        PipelineGenerationMode.WEB_SEARCH -> R.string.orchestrator_generate_mode_online
        PipelineGenerationMode.SEARCH_PLAN -> R.string.orchestrator_generate_mode_plan
    }

@Composable
private fun <T> DraftPicker(
    label: String,
    selected: String,
    options: List<T>,
    enabled: Boolean,
    optionLabel: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled && options.isNotEmpty()) {
            Text("$label · $selected")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option)) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}
