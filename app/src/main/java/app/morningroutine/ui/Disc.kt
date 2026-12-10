package app.morningroutine.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

val DiscRed = Color(0xFFE53935)
val Cream = Color(0xFFFFFBF2)
val Ink = Color(0xFF2B2B33)
val LateOrange = Color(0xFFFF8F1F)
val OkGreen = Color(0xFF2E9D5B)
val NotYetAmber = Color(0xFFF5B83D)

data class RimIcon(val icon: String, val minutesBefore: Double, val done: Boolean)

/**
 * A Time Timer style disc: the red area shows the minutes left (out of 60) and shrinks
 * clockwise toward 12 o'clock. Step icons sit on the rim where the red edge reaches them
 * at the step's start time.
 */
@Composable
fun TimerDisc(
    secondsLeft: Long,
    modifier: Modifier = Modifier,
    rim: List<RimIcon> = emptyList(),
    color: Color = DiscRed,
    showTicks: Boolean = true,
    center: @Composable () -> Unit = {},
) {
    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        val side: Dp = min(maxWidth.value, maxHeight.value).dp
        val iconSize = (side.value * 0.09f).coerceAtLeast(18f)
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f * 0.80f
            val c = Offset(size.width / 2f, size.height / 2f)
            drawCircle(Color.White, r * 1.06f, c)
            drawCircle(Color(0xFFE6E1D8), r * 1.06f, c, style = Stroke(width = r * 0.02f))
            val minutes = (secondsLeft / 60.0).coerceIn(0.0, 60.0)
            val sweep = (minutes / 60.0 * 360.0).toFloat()
            if (sweep > 0f) {
                drawArc(
                    color = color, startAngle = -90f, sweepAngle = -sweep, useCenter = true,
                    topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2, r * 2),
                )
            }
            if (showTicks) {
                for (i in 0 until 60) {
                    val a = Math.toRadians(-90.0 - i * 6.0)
                    val long = i % 5 == 0
                    val r1 = r * (if (long) 0.90f else 0.95f)
                    drawLine(
                        Ink.copy(alpha = if (long) 0.55f else 0.25f),
                        Offset(c.x + (cos(a) * r1).toFloat(), c.y + (sin(a) * r1).toFloat()),
                        Offset(c.x + (cos(a) * r).toFloat(), c.y + (sin(a) * r).toFloat()),
                        strokeWidth = if (long) r * 0.018f else r * 0.008f,
                    )
                }
            }
            drawCircle(Ink, r * 0.05f, c)
        }
        // Rim icons, placed just outside the disc edge.
        val radiusDp = side.value / 2f * 0.80f * 1.06f + iconSize * 0.55f
        rim.forEach { ri ->
            if (ri.minutesBefore > 60) return@forEach
            val a = Math.toRadians(-90.0 - ri.minutesBefore / 60.0 * 360.0)
            val x = (cos(a) * radiusDp).toFloat()
            val y = (sin(a) * radiusDp).toFloat()
            Box(
                Modifier.offset(x.dp, y.dp).alpha(if (ri.done) 0.35f else 1f),
                contentAlignment = Alignment.Center,
            ) { Text(ri.icon, fontSize = iconSize.sp) }
        }
        center()
    }
}
