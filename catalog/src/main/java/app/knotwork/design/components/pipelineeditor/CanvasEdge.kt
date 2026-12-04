package app.knotwork.design.components.pipelineeditor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Paints the editor's cubic connection and its optional direction arrow. */
fun DrawScope.drawCanvasEdge(
    start: Offset,
    control1: Offset,
    control2: Offset,
    end: Offset,
    color: Color,
    width: Float,
    highlighted: Boolean,
    portScale: Float = 1f,
) {
    val path = Path().apply {
        moveTo(start.x, start.y)
        cubicTo(control1.x, control1.y, control2.x, control2.y, end.x, end.y)
    }
    val stroke = Stroke(width = width, cap = StrokeCap.Round)
    if (!highlighted) {
        drawPath(path, color, style = stroke)
        return
    }

    val measure = PathMeasure().apply { setPath(path, forceClosed = false) }
    val arrowLength = (ArrowLength * portScale).coerceIn(MinArrowLength, MaxArrowLength).toPx()
    val clearance = (NodePortGeometry.DOT_RADIUS.dp * portScale + PortGap).toPx()
    val arrow = measure.edgeArrow(end, clearance, arrowLength, width, PortGap.toPx())
    val stem = Path()
    if (arrow == null || !measure.getSegment(0f, arrow.stemLength, stem, startWithMoveTo = true)) {
        drawPath(path, color, style = stroke)
        return
    }

    drawPath(stem, color, style = stroke)
    drawPath(
        Path().apply {
            moveTo(arrow.tip.x, arrow.tip.y)
            lineTo(arrow.left.x, arrow.left.y)
            lineTo(arrow.right.x, arrow.right.y)
            close()
        },
        color,
    )
}

/** The visible stem ends at the arrow base, leaving the port clearance empty. */
internal data class EdgeArrow(val stemLength: Float, val tip: Offset, val left: Offset, val right: Offset)

/** Walks back from the port to the nearest exit from its clearance circle. */
internal fun PathMeasure.edgeArrow(
    port: Offset,
    clearance: Float,
    arrowLength: Float,
    strokeWidth: Float,
    step: Float,
): EdgeArrow? {
    if (length <= clearance + arrowLength) return null
    val limit = (length - clearance * PORT_SEARCH_RADIUS_MULTIPLIER).coerceAtLeast(arrowLength)
    var inside = length
    var outside = (inside - step).coerceAtLeast(limit)
    while ((getPosition(outside) - port).getDistance() < clearance) {
        if (outside <= limit) return null
        inside = outside
        outside = (inside - step).coerceAtLeast(limit)
    }
    repeat(INTERSECTION_REFINEMENTS) {
        val middle = (inside + outside) / 2f
        if ((getPosition(middle) - port).getDistance() >= clearance) outside = middle else inside = middle
    }
    val stemLength = outside - arrowLength
    if (stemLength <= strokeWidth) return null
    val tip = getPosition(outside)
    val base = getPosition(stemLength)
    val heading = tip - base
    val towardsPort = port - tip
    if (heading.x * towardsPort.x + heading.y * towardsPort.y <= 0f) return null

    val halfWidth = maxOf(arrowLength * ARROW_HALF_WIDTH_FACTOR, strokeWidth)
    val perpendicular = Offset(-heading.y, heading.x) * (halfWidth / heading.getDistance())
    return EdgeArrow(stemLength, tip, base + perpendicular, base - perpendicular)
}

private val ArrowLength = 12.dp
private val MinArrowLength = 10.dp
private val MaxArrowLength = 18.dp
private val PortGap = 1.dp
private const val ARROW_HALF_WIDTH_FACTOR = 0.45f
private const val PORT_SEARCH_RADIUS_MULTIPLIER = 3f
private const val INTERSECTION_REFINEMENTS = 6
