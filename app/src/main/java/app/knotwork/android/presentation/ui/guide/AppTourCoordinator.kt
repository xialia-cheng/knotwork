package app.knotwork.android.presentation.ui.guide

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Process-scoped relay that lets any screen (such as the More tab or Beginner Checklist)
 * request an immediate replay of the main-shell interactive spotlight tour.
 */
@Singleton
class AppTourCoordinator @Inject constructor() {

    private val _replayActive = MutableStateFlow(false)

    /** Emits `true` when the user explicitly asked to replay the spotlight tour. */
    val replayActive: StateFlow<Boolean> = _replayActive.asStateFlow()

    /** Triggers the interactive spotlight tour from step 1. */
    fun requestReplay() {
        _replayActive.value = true
    }

    /** Clears an active replay request once the tour is completed or skipped. */
    fun clearReplay() {
        _replayActive.value = false
    }
}
