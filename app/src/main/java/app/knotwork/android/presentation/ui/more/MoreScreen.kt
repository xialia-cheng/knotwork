package app.knotwork.android.presentation.ui.more

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import app.knotwork.android.R
import app.knotwork.design.icons.AppIcons
import app.knotwork.design.screens.more.MoreContent
import app.knotwork.design.screens.more.MoreRow
import app.knotwork.design.screens.more.MoreSection
import app.knotwork.design.screens.more.MoreStrings
import app.knotwork.design.screens.more.MoreViewState

/**
 * Landing screen of the "More" bottom-nav tab. Renders the Knotwork
 * [MoreContent] surface with the secondary-destination navigation rows, live
 * counters, and a footer status pill summarising recent outbound network
 * activity.
 */
@Composable
fun MoreScreen(
    onNavigateToMemory: () -> Unit,
    onNavigateToModels: () -> Unit,
    onNavigateToMonitoring: () -> Unit,
    onNavigateToTaskMonitor: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToPrompts: () -> Unit,
    onNavigateToSkills: () -> Unit,
    onNavigateToTriggers: () -> Unit,
    onNavigateToAbout: () -> Unit,
    onNavigateToHelp: () -> Unit,
    onNavigateToLibrary: () -> Unit,
    onNavigateToFiles: () -> Unit,
    onNavigateToChatArchive: () -> Unit,
    viewModel: MoreViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val subtitles = MoreSubtitles.of(uiState, LocalContext.current)
    val state = uiState.toViewState(
        subtitles = subtitles,
        sections = MoreSectionLabels(
            automation = stringResource(R.string.more_section_automation),
            content = stringResource(R.string.more_section_content),
            blocks = stringResource(R.string.more_section_blocks),
            app = stringResource(R.string.more_section_app),
        ),
        automation = MoreAutomationInputs(
            titleTriggers = stringResource(R.string.more_row_triggers),
            subtitleTriggers = stringResource(R.string.more_triggers_subtitle),
            titleLibrary = stringResource(R.string.more_row_library),
            titleTasks = stringResource(R.string.more_row_task_monitor),
            onTriggers = onNavigateToTriggers,
            onLibrary = onNavigateToLibrary,
            onTasks = onNavigateToTaskMonitor,
        ),
        content = MoreContentInputs(
            titleMemory = stringResource(R.string.more_row_memory),
            titleFiles = stringResource(R.string.more_row_files),
            titleArchive = stringResource(R.string.more_row_chat_archive),
            subtitleArchive = if (uiState.archivedChats == 0) {
                stringResource(R.string.more_chat_archive_subtitle_empty)
            } else {
                pluralStringResource(
                    R.plurals.more_chat_archive_subtitle,
                    uiState.archivedChats,
                    uiState.archivedChats,
                )
            },
            onMemory = onNavigateToMemory,
            onFiles = onNavigateToFiles,
            onArchive = onNavigateToChatArchive,
        ),
        blocks = MoreBlocksInputs(
            titlePrompts = stringResource(R.string.more_row_prompts),
            titleSkills = stringResource(R.string.more_skills_title),
            subtitleSkills = stringResource(R.string.more_skills_subtitle),
            titleModels = stringResource(R.string.more_row_models),
            onPrompts = onNavigateToPrompts,
            onSkills = onNavigateToSkills,
            onModels = onNavigateToModels,
        ),
        app = MoreAppInputs(
            titleSettings = stringResource(R.string.more_row_settings),
            titleHelp = stringResource(R.string.more_row_help),
            helpSubtitle = stringResource(R.string.more_row_help_sub),
            titleMetrics = stringResource(R.string.more_row_monitoring),
            titleAbout = stringResource(R.string.more_row_about),
            onSettings = onNavigateToSettings,
            onHelp = onNavigateToHelp,
            onMetrics = onNavigateToMonitoring,
            onAbout = onNavigateToAbout,
        ),
    )
    MoreContent(
        state = state,
        modifier = Modifier.testTag(MORE_ROOT_TEST_TAG),
        strings = MoreStrings(
            title = stringResource(R.string.nav_tab_more),
            subtitle = stringResource(R.string.more_subtitle),
        ),
    )
}

internal data class MoreSectionLabels(val automation: String, val content: String, val blocks: String, val app: String)

internal data class MoreAutomationInputs(
    val titleTriggers: String,
    val subtitleTriggers: String,
    val titleLibrary: String,
    val titleTasks: String,
    val onTriggers: () -> Unit,
    val onLibrary: () -> Unit,
    val onTasks: () -> Unit,
)

internal data class MoreContentInputs(
    val titleMemory: String,
    val titleFiles: String,
    val titleArchive: String,
    val subtitleArchive: String,
    val onMemory: () -> Unit,
    val onFiles: () -> Unit,
    val onArchive: () -> Unit,
)

internal data class MoreBlocksInputs(
    val titlePrompts: String,
    val titleSkills: String,
    val subtitleSkills: String,
    val titleModels: String,
    val onPrompts: () -> Unit,
    val onSkills: () -> Unit,
    val onModels: () -> Unit,
)

internal data class MoreAppInputs(
    val titleSettings: String,
    val titleHelp: String,
    val helpSubtitle: String,
    val titleMetrics: String,
    val titleAbout: String,
    val onSettings: () -> Unit,
    val onHelp: () -> Unit,
    val onMetrics: () -> Unit,
    val onAbout: () -> Unit,
)

/**
 * Build the catalog view state from the live UI state + localized labels.
 *
 * @param subtitles The rows' counters, already worded in the interface language.
 */
internal fun MoreUiState.toViewState(
    subtitles: MoreSubtitles,
    sections: MoreSectionLabels,
    automation: MoreAutomationInputs,
    content: MoreContentInputs,
    blocks: MoreBlocksInputs,
    app: MoreAppInputs,
): MoreViewState = MoreViewState(
    // Four named sections of three, in the order "why you opened More, most
    // often first". Triggers moves from the seventh row to the first: a closed
    // test found it after two hours of looking. `Diagnostics` is deliberately
    // not a section — only Live metrics would live in it, and a section of one
    // is a heading pretending to be structure, so it joins App.
    sections = listOf(
        MoreSection(
            id = "automation",
            title = sections.automation,
            rows = listOf(
                MoreRow(
                    id = "triggers",
                    title = automation.titleTriggers,
                    subtitle = automation.subtitleTriggers,
                    icon = AppIcons.Trigger,
                    onClick = automation.onTriggers,
                ),
                MoreRow(
                    id = "library",
                    title = automation.titleLibrary,
                    subtitle = subtitles.library,
                    icon = AppIcons.Bookmark,
                    onClick = automation.onLibrary,
                ),
                MoreRow(
                    id = "tasks",
                    title = automation.titleTasks,
                    subtitle = subtitles.tasks,
                    icon = AppIcons.History,
                    badge = tasksBadge,
                    onClick = automation.onTasks,
                ),
            ),
        ),
        MoreSection(
            id = "content",
            title = sections.content,
            rows = listOf(
                MoreRow(
                    id = "memory",
                    title = content.titleMemory,
                    subtitle = subtitles.memory,
                    icon = AppIcons.Brain,
                    onClick = content.onMemory,
                ),
                MoreRow(
                    id = "files",
                    title = content.titleFiles,
                    subtitle = subtitles.files,
                    icon = AppIcons.Folder,
                    onClick = content.onFiles,
                ),
                // Always shown, even at zero, because the drawer's own entry is
                // hidden then and the feature must stay discoverable. The count
                // lives in the subtitle, never a badge.
                MoreRow(
                    id = "archive",
                    title = content.titleArchive,
                    subtitle = content.subtitleArchive,
                    icon = AppIcons.Archive,
                    onClick = content.onArchive,
                ),
            ),
        ),
        MoreSection(
            id = "blocks",
            title = sections.blocks,
            rows = listOf(
                MoreRow(
                    id = "prompts",
                    title = blocks.titlePrompts,
                    subtitle = subtitles.prompts,
                    icon = AppIcons.Sliders,
                    onClick = blocks.onPrompts,
                ),
                MoreRow(
                    id = "skills",
                    title = blocks.titleSkills,
                    subtitle = blocks.subtitleSkills,
                    icon = AppIcons.Skill,
                    onClick = blocks.onSkills,
                ),
                // Models is not content: you do not author it, you install it.
                MoreRow(
                    id = "models",
                    title = blocks.titleModels,
                    subtitle = subtitles.models,
                    icon = AppIcons.Ram,
                    onClick = blocks.onModels,
                ),
            ),
        ),
        appSection(
            title = sections.app,
            subtitles = subtitles,
            app = app,
        ),
    ),
    networkStatus = subtitles.network.takeIf { it.isNotEmpty() },
    networkStatusOk = subtitles.networkOk,
)

/** Stable test tag for the More screen root — used by instrumented tests. */
const val MORE_ROOT_TEST_TAG: String = "more_root"

private fun appSection(title: String, subtitles: MoreSubtitles, app: MoreAppInputs): MoreSection = MoreSection(
    id = "app",
    title = title,
    rows = listOf(
        MoreRow(
            id = "settings",
            title = app.titleSettings,
            subtitle = subtitles.settings,
            icon = AppIcons.Cog,
            onClick = app.onSettings,
        ),
        // Documentation is not "about the app", but it is *of* it, and `App` is
        // the section an Android user already reaches for. About keeps the last
        // position because it is the terminus: version, licences, reset.
        MoreRow(
            id = "help",
            title = app.titleHelp,
            subtitle = app.helpSubtitle,
            icon = AppIcons.Book,
            onClick = app.onHelp,
        ),
        MoreRow(
            id = "metrics",
            title = app.titleMetrics,
            subtitle = subtitles.metrics,
            icon = AppIcons.Bolt,
            onClick = app.onMetrics,
        ),
        MoreRow(
            id = "about",
            title = app.titleAbout,
            subtitle = subtitles.about,
            icon = AppIcons.Spark,
            onClick = app.onAbout,
        ),
    ),
)
