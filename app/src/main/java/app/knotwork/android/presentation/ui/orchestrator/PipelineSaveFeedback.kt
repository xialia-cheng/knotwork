package app.knotwork.android.presentation.ui.orchestrator

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.knotwork.android.R
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

/** A single save confirmation owned by the destination that will display it. */
data class PipelineSaveNotice(val id: Long, val returnsToLibrary: Boolean)

/** Consumes confirmations only when their destination is interactive. */
@Composable
internal fun PipelineSaveFeedback(viewModel: OrchestratorViewModel, hostState: SnackbarHostState, inLibrary: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val message = stringResource(R.string.pipeline_editor_save_done)
    val close = stringResource(R.string.common_close)
    val recommendation = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = SAVE_MESSAGE_TIMEOUT_MS,
        containsText = true,
        containsControls = true,
    )
    val timeout = saveNoticeTimeout(recommendation)
    LaunchedEffect(viewModel, hostState, lifecycle, inLibrary, message, close, timeout) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.uiState.map { state -> state.saveNotice?.takeIf { it.returnsToLibrary == inLibrary } }
                .filterNotNull()
                .distinctUntilChanged()
                .collectLatest { notice ->
                    if (viewModel.consumeSaveNotice(notice)) {
                        withTimeoutOrNull(timeout) {
                            hostState.showSnackbar(message, actionLabel = close, duration = SnackbarDuration.Short)
                        }
                    }
                }
        }
    }
}

/** Keeps an invalid or effectively infinite platform recommendation from stranding a toast. */
internal fun saveNoticeTimeout(recommendation: Long?): Long =
    recommendation?.takeIf { it in SAVE_MESSAGE_TIMEOUT_MS..MAX_SAVE_MESSAGE_TIMEOUT_MS } ?: SAVE_MESSAGE_TIMEOUT_MS

private const val SAVE_MESSAGE_TIMEOUT_MS = 4_000L
private const val MAX_SAVE_MESSAGE_TIMEOUT_MS = 120_000L
