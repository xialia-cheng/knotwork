package app.knotwork.android.presentation.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import app.knotwork.design.screens.settings.AppearanceFontPicker
import app.knotwork.design.screens.settings.AppearanceSettingsContent

/** Displays appearance controls and applies edits to the settings repository. */
@Composable
fun AppearanceSettingsSection(viewModel: AppearanceSettingsViewModel = hiltViewModel()) {
    val value by viewModel.settings.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AppearanceSettingsContent(
            source = value.source,
            preset = value.preset,
            color = Color(value.customColor),
            vivid = value.vivid,
            mode = value.mode,
            pureBlack = value.pureBlack,
            onSource = { selected -> viewModel.update { it.copy(source = selected) } },
            onPreset = { selected -> viewModel.update { it.copy(preset = selected) } },
            onChannel = viewModel::previewColorChannel,
            onChannelChangeFinished = viewModel::commitColorChannel,
            onVivid = { selected -> viewModel.update { it.copy(vivid = selected) } },
            onMode = { selected -> viewModel.update { it.copy(mode = selected) } },
            onPureBlack = { selected -> viewModel.update { it.copy(pureBlack = selected) } },
        )
        AppearanceFontPicker(
            useClassicFonts = value.useClassicFonts,
            onSelect = { selected -> viewModel.update { it.copy(useClassicFonts = selected) } },
        )
    }
}
