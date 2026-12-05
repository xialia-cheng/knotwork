package app.knotwork.design.components.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.knotwork.design.components.buttons.KnotworkTextButton
import app.knotwork.design.components.text.Text
import app.knotwork.design.icons.AppIcons
import app.knotwork.design.theme.KnotworkTheme
import app.knotwork.design.tokens.KnotworkTextStyles

/**
 * Single checkable onboarding item inside [BeginnerChecklistCard].
 *
 * @property id Stable identifier for keys.
 * @property title Short task label.
 * @property subtitle Brief explanation of how to complete the step.
 * @property completed Whether the app detected this step as finished.
 * @property onClick Navigates to the screen where the user can complete the step.
 */
data class BeginnerChecklistItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val completed: Boolean,
    val onClick: () -> Unit,
)

/**
 * Immutable model for [BeginnerChecklistCard].
 *
 * @property title Card heading.
 * @property progressLabel Compact progress counter (e.g. `"2/4"`).
 * @property replayTourLabel Action button label for replaying the interactive spotlight tour.
 * @property dismissContentDescription Accessibility label for dismissing the card.
 * @property items Ordered list of setup tasks.
 * @property onReplayTour Invoked when the user wants to replay the spotlight tour.
 * @property onDismiss Invoked when the user dismisses the checklist card.
 */
data class BeginnerChecklistUiModel(
    val title: String,
    val progressLabel: String,
    val replayTourLabel: String,
    val dismissContentDescription: String,
    val items: List<BeginnerChecklistItem>,
    val onReplayTour: () -> Unit,
    val onDismiss: () -> Unit,
)

private val CHECK_CIRCLE_SIZE = 20.dp
private val CHECK_ICON_SIZE = 13.dp
private val DISMISS_ICON_SIZE = 16.dp

/**
 * Collapsible beginner setup checklist card rendered on the More tab. Displays live
 * completion checkmarks, lets each row jump straight to its destination, and offers
 * a quick button to replay the interactive spotlight tour.
 *
 * @param model Immutable card state and callbacks.
 * @param modifier Modifier applied to the outer container.
 */
@Composable
fun BeginnerChecklistCard(model: BeginnerChecklistUiModel, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(true) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = KnotworkTheme.spacing.sp4, vertical = KnotworkTheme.spacing.sp2)
            .clip(KnotworkTheme.shapes.lg)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, KnotworkTheme.extended.divider, KnotworkTheme.shapes.lg),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(
                    start = KnotworkTheme.spacing.sp4,
                    top = KnotworkTheme.spacing.sp3,
                    bottom = KnotworkTheme.spacing.sp3,
                    end = KnotworkTheme.spacing.sp2,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = model.title,
                    style = KnotworkTextStyles.TitleMd,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = model.progressLabel,
                    style = KnotworkTextStyles.MonoSm,
                    color = KnotworkTheme.extended.onSurfaceMuted,
                )
            }
            IconButton(onClick = model.onDismiss) {
                Icon(
                    imageVector = AppIcons.X,
                    contentDescription = model.dismissContentDescription,
                    tint = KnotworkTheme.extended.onSurfaceMuted,
                    modifier = Modifier.size(DISMISS_ICON_SIZE),
                )
            }
        }

        if (expanded) {
            HorizontalDivider(color = KnotworkTheme.extended.divider)
            model.items.forEachIndexed { index, item ->
                ChecklistRow(item = item)
                if (index < model.items.lastIndex) {
                    HorizontalDivider(
                        color = KnotworkTheme.extended.divider,
                        modifier = Modifier.padding(horizontal = KnotworkTheme.spacing.sp4),
                    )
                }
            }
            HorizontalDivider(color = KnotworkTheme.extended.divider)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = KnotworkTheme.spacing.sp2, vertical = KnotworkTheme.spacing.sp1),
                horizontalArrangement = Arrangement.End,
            ) {
                KnotworkTextButton(text = model.replayTourLabel, onClick = model.onReplayTour)
            }
        }
    }
}

@Composable
private fun ChecklistRow(item: BeginnerChecklistItem) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = item.onClick)
            .padding(horizontal = KnotworkTheme.spacing.sp4, vertical = KnotworkTheme.spacing.sp3),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KnotworkTheme.spacing.sp3),
    ) {
        val circleBg = if (item.completed) {
            KnotworkTheme.extended.signalSuccess
        } else {
            MaterialTheme.colorScheme.surface
        }
        val borderColor = if (item.completed) {
            KnotworkTheme.extended.signalSuccess
        } else {
            KnotworkTheme.extended.divider
        }
        Box(
            modifier = Modifier
                .size(CHECK_CIRCLE_SIZE)
                .clip(CircleShape)
                .background(circleBg)
                .border(1.dp, borderColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (item.completed) {
                Icon(
                    imageVector = AppIcons.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(CHECK_ICON_SIZE),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = KnotworkTextStyles.BodyBase,
                color = if (item.completed) {
                    KnotworkTheme.extended.onSurfaceMuted
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            Text(
                text = item.subtitle,
                style = KnotworkTextStyles.BodySm,
                color = KnotworkTheme.extended.onSurfaceMuted,
            )
        }
    }
}
