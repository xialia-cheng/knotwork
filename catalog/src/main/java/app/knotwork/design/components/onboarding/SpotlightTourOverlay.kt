package app.knotwork.design.components.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.knotwork.design.components.buttons.KnotworkPrimaryButton
import app.knotwork.design.components.buttons.KnotworkTextButton
import app.knotwork.design.components.text.Text
import app.knotwork.design.theme.KnotworkTheme
import app.knotwork.design.tokens.KnotworkTextStyles

/**
 * Immutable data for one step of [SpotlightTourOverlay].
 *
 * @property id Stable identifier matching a registered target anchor.
 * @property title Short heading shown on the callout card.
 * @property body Concise explanation of what this area does.
 */
data class SpotlightTourStep(val id: String, val title: String, val body: String)

/**
 * Localised button labels for [SpotlightTourOverlay].
 *
 * @property skip Label for dismissing the tour early.
 * @property previous Label for stepping back.
 * @property next Label for advancing to the next step.
 * @property finish Label for completing the final step.
 */
data class SpotlightTourLabels(
    val skip: String = "Skip",
    val previous: String = "Back",
    val next: String = "Next",
    val finish: String = "Done",
)

private const val SCRIM_ALPHA = 0.68f
private val SPOTLIGHT_PADDING = 6.dp
private val SPOTLIGHT_CORNER = 14.dp
private val SPOTLIGHT_RING_STROKE = 2.dp
private val DOT_SIZE = 7.dp
private val CARD_BOTTOM_CLEARANCE = 96.dp

/**
 * Full-screen interactive spotlight tour overlay that dims the host surface, punches a
 * rounded cutout around [targetRect], and anchors an instructional callout card with
 * step indicators and Back / Next / Skip controls.
 *
 * @param step Current step content to display.
 * @param stepIndex Zero-based index of [step].
 * @param totalSteps Total number of steps in the tour.
 * @param targetRect Screen-space bounds of the highlighted target, or `null` to center the card.
 * @param labels Localised control labels.
 * @param onPrevious Invoked when the user taps Back.
 * @param onNext Invoked when the user taps Next or Done.
 * @param onSkip Invoked when the user skips the tour.
 * @param modifier Modifier applied to the root overlay container.
 */
@Composable
fun SpotlightTourOverlay(
    step: SpotlightTourStep,
    stepIndex: Int,
    totalSteps: Int,
    targetRect: Rect?,
    labels: SpotlightTourLabels,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ringColor = MaterialTheme.colorScheme.primary
    val scrimColor = Color.Black.copy(alpha = SCRIM_ALPHA)
    val consumeClicks = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(interactionSource = consumeClicks, indication = null, onClick = {}),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen),
        ) {
            drawRect(color = scrimColor)
            if (targetRect != null && !targetRect.isEmpty) {
                val pad = SPOTLIGHT_PADDING.toPx()
                val corner = SPOTLIGHT_CORNER.toPx()
                val topLeft = Offset(targetRect.left - pad, targetRect.top - pad)
                val rectSize = Size(targetRect.width + pad * 2f, targetRect.height + pad * 2f)
                drawRoundRect(
                    color = Color.Transparent,
                    topLeft = topLeft,
                    size = rectSize,
                    cornerRadius = CornerRadius(corner, corner),
                    blendMode = BlendMode.Clear,
                )
                drawRoundRect(
                    color = ringColor,
                    topLeft = topLeft,
                    size = rectSize,
                    cornerRadius = CornerRadius(corner, corner),
                    style = Stroke(width = SPOTLIGHT_RING_STROKE.toPx()),
                )
            }
        }

        val cardAlignment = if (targetRect != null && targetRect.top > 0f) {
            Alignment.BottomCenter
        } else {
            Alignment.Center
        }
        val cardBottomPadding = if (targetRect != null) CARD_BOTTOM_CLEARANCE else KnotworkTheme.spacing.sp4

        TourCalloutCard(
            step = step,
            stepIndex = stepIndex,
            totalSteps = totalSteps,
            labels = labels,
            onPrevious = onPrevious,
            onNext = onNext,
            onSkip = onSkip,
            modifier = Modifier
                .align(cardAlignment)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = KnotworkTheme.spacing.sp4)
                .padding(bottom = cardBottomPadding),
        )
    }
}

@Composable
private fun TourCalloutCard(
    step: SpotlightTourStep,
    stepIndex: Int,
    totalSteps: Int,
    labels: SpotlightTourLabels,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isFirst = stepIndex <= 0
    val isLast = stepIndex >= totalSteps - 1
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(KnotworkTheme.shapes.lg)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, KnotworkTheme.extended.divider, KnotworkTheme.shapes.lg)
            .padding(KnotworkTheme.spacing.sp4),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(KnotworkTheme.spacing.sp1)) {
                repeat(totalSteps) { index ->
                    val dotColor = if (index == stepIndex) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        KnotworkTheme.extended.divider
                    }
                    Box(
                        modifier = Modifier
                            .size(DOT_SIZE)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                }
            }
            Text(
                text = "${stepIndex + 1}/$totalSteps",
                style = KnotworkTextStyles.MonoSm,
                color = KnotworkTheme.extended.onSurfaceMuted,
            )
        }
        Spacer(modifier = Modifier.height(KnotworkTheme.spacing.sp3))
        Text(
            text = step.title,
            style = KnotworkTextStyles.TitleMd,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(KnotworkTheme.spacing.sp2))
        Text(
            text = step.body,
            style = KnotworkTextStyles.BodyBase,
            color = KnotworkTheme.extended.onSurfaceMuted,
        )
        Spacer(modifier = Modifier.height(KnotworkTheme.spacing.sp4))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            KnotworkTextButton(text = labels.skip, onClick = onSkip)
            Row(horizontalArrangement = Arrangement.spacedBy(KnotworkTheme.spacing.sp2)) {
                if (!isFirst) {
                    KnotworkTextButton(text = labels.previous, onClick = onPrevious)
                }
                KnotworkPrimaryButton(
                    text = if (isLast) labels.finish else labels.next,
                    onClick = onNext,
                )
            }
        }
    }
}
