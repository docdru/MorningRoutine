package app.morningroutine.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

val Cream = Color(0xFFFFFBF2)
val Ink = Color(0xFF2B2B33)
val LateOrange = Color(0xFFFF8F1F)
val OkGreen = Color(0xFF2E9D5B)
val NotYetAmber = Color(0xFFF5B83D)

/** One time slice on the disc, as fractions of the whole routine (0 = first slice starts, 1 = leave). */
data class DiscSlice(val icon: String, val color: Color, val start: Float, val end: Float)

/**
 * The routine as one circle of coloured slices, one per step, each with its icon. A hand moves
 * clockwise from 12 o'clock and the time that has passed fades out. Nothing else: the kid reads
 * the colours and icons, not numbers.
 */
@Composable
fun SliceDisc(
    slices: List<DiscSlice>,
    progress: Float,
    modifier: Modifier = Modifier,
    currentIndex: Int = -1,
    showIcons: Boolean = true,
    onCurrentClick: (() -> Unit)? = null,
) {
    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        val side: Dp = min(maxWidth.value, maxHeight.value).dp
        val p = progress.coerceIn(0f, 1f)
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f * 0.97f
            val c = Offset(size.width / 2f, size.height / 2f)
            val box = Size(r * 2, r * 2)
            val tl = Offset(c.x - r, c.y - r)
            slices.forEach { sl ->
                val sweep = (sl.end - sl.start) * 360f
                if (sweep > 0f) drawArc(sl.color, -90f + sl.start * 360f, sweep, useCenter = true, topLeft = tl, size = box)
            }
            // Thin gaps between slices.
            slices.forEach { sl ->
                val a = Math.toRadians(-90.0 + sl.start * 360.0)
                drawLine(Cream, c, Offset(c.x + (cos(a) * r).toFloat(), c.y + (sin(a) * r).toFloat()), strokeWidth = r * 0.018f)
            }
            if (p > 0f) drawArc(Cream.copy(alpha = 0.85f), -90f, p * 360f, useCenter = true, topLeft = Offset(tl.x - 2f, tl.y - 2f), size = Size(box.width + 4f, box.height + 4f))
            val a = Math.toRadians(-90.0 + p * 360.0)
            drawLine(
                Ink, c, Offset(c.x + (cos(a) * r * 0.98f).toFloat(), c.y + (sin(a) * r * 0.98f).toFloat()),
                strokeWidth = r * 0.025f, cap = StrokeCap.Round,
            )
            drawCircle(Ink, r * 0.055f, c)
        }
        if (showIcons) {
            val radiusDp = side.value / 2f * 0.97f * 0.64f
            slices.forEachIndexed { i, sl ->
                if (sl.end - sl.start <= 0f) return@forEachIndexed
                val mid = Math.toRadians(-90.0 + (sl.start + sl.end) / 2.0 * 360.0)
                val current = i == currentIndex
                val size = side.value * (if (current) 0.13f else 0.085f)
                val x = (cos(mid) * radiusDp).toFloat()
                val y = (sin(mid) * radiusDp).toFloat()
                var m = Modifier.offset(x.dp, y.dp)
                if (current && onCurrentClick != null) m = m.clip(CircleShape).clickable(onClick = onCurrentClick)
                Box(m.padding(6.dp), contentAlignment = Alignment.Center) { Text(sl.icon, fontSize = size.sp) }
            }
        }
    }
}
