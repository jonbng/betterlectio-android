package dk.betterlectio.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dk.betterlectio.android.feature.absence.AbsenceForecast
import dk.betterlectio.android.feature.absence.AbsencePresentation

/**
 * Percentage circle — iOS AbsenceView / Flutter absence_percentage_circle.
 * @param fraction 0.0–1.0 absence rate; null (Lectio didn't show it, or it couldn't be
 *   read) draws an empty neutral ring with "—", never 0 %.
 * @param approved when true, shows a green check (iOS godskrevet indicator)
 * @param limitPercent the student's own limit (e.g. 10.0). When set, a full ring means
 *   "at the limit" and the colour says how close you are; the label stays the real %.
 */
@Composable
fun AbsenceRing(
    fraction: Double?,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    trackColor: Color = Color.Unspecified,
    /** Summary bands (iOS absenceColor): green &lt;5, yellow &lt;10, orange &lt;15, else red. */
    useSummaryBands: Boolean = true,
    approved: Boolean = false,
    /** One decimal like iOS "%.1f%%"; false uses whole percent for compact entry rings. */
    oneDecimal: Boolean = true,
    limitPercent: Double? = null,
) {
    val pct = fraction?.let { (it * 100).coerceIn(0.0, 100.0) }
    val sweepFraction = when {
        pct == null -> 0.0
        limitPercent != null -> AbsenceForecast.limitFill(pct, limitPercent)
        else -> (fraction ?: 0.0).coerceIn(0.0, 1.0)
    }
    val color = when {
        approved -> Color(0xFF2E7D32)
        pct == null -> MaterialTheme.colorScheme.onSurfaceVariant
        limitPercent != null && limitPercent > 0 -> limitBandColor(pct / limitPercent)
        useSummaryBands -> summaryBandColor(pct)
        else -> entryBandColor(pct)
    }
    val resolvedTrack = if (trackColor == Color.Unspecified) color.copy(alpha = 0.2f) else trackColor
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val stroke = Stroke(width = size.toPx() * 0.12f, cap = StrokeCap.Round)
            drawArc(
                color = resolvedTrack,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = stroke,
            )
            drawArc(
                color = color,
                startAngle = -90f,
                sweepAngle = (360f * sweepFraction.toFloat()).coerceIn(0f, 360f),
                useCenter = false,
                style = stroke,
            )
        }
        if (approved) {
            Icon(
                Icons.Default.Check,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(size * 0.38f),
            )
        } else {
            val label = when {
                pct == null -> AbsencePresentation.MISSING
                oneDecimal -> "%.1f%%".format(pct)
                else -> "%.0f%%".format(pct)
            }
            Text(
                label,
                fontSize = if (size < 50.dp) 10.sp else 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = color,
            )
        }
    }
}

/**
 * Colour against a personal limit: [ratio] = absence % / limit %.
 * Green well under, amber from 80 % of the limit, red at or over it.
 */
fun limitBandColor(ratio: Double): Color = when {
    ratio < 0.8 -> Color(0xFF2E7D32)
    ratio < 1.0 -> Color(0xFFEF6C00)
    else -> Color(0xFFC62828)
}

/** iOS AbsenceViewModel.absenceColor */
fun summaryBandColor(pct: Double): Color = when {
    pct < 5 -> Color(0xFF2E7D32)
    pct < 10 -> Color(0xFFF9A825)
    pct < 15 -> Color(0xFFEF6C00)
    else -> Color(0xFFC62828)
}

/** iOS absencePercentColor for entry rings */
fun entryBandColor(pct: Double): Color = when {
    pct == 0.0 -> Color(0xFF2E7D32)
    pct < 50 -> Color(0xFFEF6C00)
    else -> Color(0xFFC62828)
}
