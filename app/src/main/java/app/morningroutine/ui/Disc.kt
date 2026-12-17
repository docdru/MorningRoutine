package app.morningroutine.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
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

val DiscRed = Color(0xFFE53935)
val Cream = Color(0xFFFFFBF2)
val Ink = Color(0xFF2B2B33)
val LateOrange = Color(0xFFFF8F1F)
val OkGreen = Color(0xFF2E9D5B)
val NotYetAmber = Color(0xFFF5B83D)

/**
 * One time slice on the clock face, as positions on a 60-minute dial (0 = full hour at 12 o'clock,
 * 0.5 = half past). [end] can be past 1 when the slice runs over the full hour.
 */
data class DiscSlice(val icon: String, val color: Color, val start: Float, val end: Float)

/** Five-minute marks, so the clock reads like a real one. */
private fun DrawScope.fiveMinuteMarks(c: Offset, r: Float) {
    for (i in 0 until 12) {
        val a = Math.toRadians(-90.0 + i * 30.0)
        val r1 = r * (if (i % 3 == 0) 0.88f else 0.93f)
        drawLine(
            Ink.copy(alpha = 0.35f),
            Offset(c.x + (cos(a) * r1).toFloat(), c.y + (sin(a) * r1).toFloat()),
            Offset(c.x + (cos(a) * r).toFloat(), c.y + (sin(a) * r).toFloat()),
            strokeWidth = r * (if (i % 3 == 0) 0.02f else 0.012f), cap = StrokeCap.Round,
        )
    }
}

/**
 * The routine as coloured slices on a real clock face: each step sits at its real minutes (a step
 * ending at 7:55 ends at the 55-minute mark), the rest of the hour stays white. A minute hand shows
 * the time now and the part of the morning that has passed fades out. The kid reads the colours and
 * icons, not numbers.
 */
@Composable
fun SliceDisc(
    slices: List<DiscSlice>,
    /** Clock positions of the time now and of where the shown morning starts (for the fade). */
    now: Float,
    passedFrom: Float,
    modifier: Modifier = Modifier,
    currentIndex: Int = -1,
    showIcons: Boolean = true,
    center: @Composable () -> Unit = {},
) {
    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        val side: Dp = min(maxWidth.value, maxHeight.value).dp
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f * 0.97f
            val c = Offset(size.width / 2f, size.height / 2f)
            val box = Size(r * 2, r * 2)
            val tl = Offset(c.x - r, c.y - r)
            drawCircle(Color.White, r, c)
            drawCircle(Color(0xFFE6E1D8), r, c, style = Stroke(width = r * 0.015f))
            slices.forEach { sl ->
                val sweep = (sl.end - sl.start) * 360f
                if (sweep > 0f) drawArc(sl.color, -90f + sl.start * 360f, sweep, useCenter = true, topLeft = tl, size = box)
            }
            // Thin gaps between slices.
            slices.forEach { sl ->
                val a = Math.toRadians(-90.0 + sl.start * 360.0)
                drawLine(Cream, c, Offset(c.x + (cos(a) * r).toFloat(), c.y + (sin(a) * r).toFloat()), strokeWidth = r * 0.018f)
            }
            val passed = ((now - passedFrom).mod(1f)) * 360f
            if (passed > 0f) drawArc(Color.White.copy(alpha = 0.85f), -90f + passedFrom * 360f, passed, useCenter = true, topLeft = Offset(tl.x - 2f, tl.y - 2f), size = Size(box.width + 4f, box.height + 4f))
            fiveMinuteMarks(c, r)
            val a = Math.toRadians(-90.0 + now * 360.0)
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
                val size = side.value * (if (current) 0.11f else 0.085f)
                val x = (cos(mid) * radiusDp).toFloat()
                val y = (sin(mid) * radiusDp).toFloat()
                Box(Modifier.offset(x.dp, y.dp).padding(6.dp), contentAlignment = Alignment.Center) { Text(sl.icon, fontSize = size.sp) }
            }
        }
        center()
    }
}

/** A step icon on the clock rim, at the clock position (0..1 of the hour) where it has to be finished. */
data class RimIcon(val icon: String, val at: Float, val done: Boolean)

/**
 * One colour on a real clock face: the red area runs from the time now ([from], a clock position)
 * clockwise to leave time, so it shrinks as the minute passes. A morning ending at 7:55 leaves the
 * last 5 minutes before the hour white. Each step's icon sits on the rim where that step has to be
 * finished. [sweep] is the red part as a fraction of the hour (at most 1).
 */
@Composable
fun TimerFace(
    from: Float,
    sweep: Float,
    rim: List<RimIcon>,
    modifier: Modifier = Modifier,
    showIcons: Boolean = true,
    center: @Composable () -> Unit = {},
) {
    BoxWithConstraints(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        val side: Dp = min(maxWidth.value, maxHeight.value).dp
        val outer = if (showIcons) 0.78f else 0.97f
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f * outer
            val c = Offset(size.width / 2f, size.height / 2f)
            drawCircle(Color.White, r * 1.05f, c)
            drawCircle(Color(0xFFE6E1D8), r * 1.05f, c, style = Stroke(width = r * 0.02f))
            val deg = sweep.coerceIn(0f, 1f) * 360f
            if (deg > 0f) drawArc(DiscRed, -90f + from * 360f, deg, useCenter = true, topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2, r * 2))
            // Minute ticks, a long one every 5 minutes.
            for (i in 0 until 60) {
                val a = Math.toRadians(-90.0 + i * 6.0)
                val long = i % 5 == 0
                val r1 = r * (if (long) 0.90f else 0.95f)
                drawLine(
                    Ink.copy(alpha = if (long) 0.5f else 0.2f),
                    Offset(c.x + (cos(a) * r1).toFloat(), c.y + (sin(a) * r1).toFloat()),
                    Offset(c.x + (cos(a) * r).toFloat(), c.y + (sin(a) * r).toFloat()),
                    strokeWidth = if (long) r * 0.016f else r * 0.007f,
                )
            }
            // A bold mark at each finish time, so the kid sees where the red has to reach.
            rim.forEach { ri ->
                val a = Math.toRadians(-90.0 + ri.at * 360.0)
                drawLine(
                    Ink.copy(alpha = if (ri.done) 0.25f else 0.85f),
                    Offset(c.x + (cos(a) * r * 0.82f).toFloat(), c.y + (sin(a) * r * 0.82f).toFloat()),
                    Offset(c.x + (cos(a) * r * 1.05f).toFloat(), c.y + (sin(a) * r * 1.05f).toFloat()),
                    strokeWidth = r * 0.03f, cap = StrokeCap.Round,
                )
            }
            drawCircle(Ink, r * 0.05f, c)
        }
        if (showIcons) {
            val iconSize = side.value * 0.085f
            val radiusDp = side.value / 2f * outer * 1.05f + iconSize * 0.75f
            rim.forEach { ri ->
                val a = Math.toRadians(-90.0 + ri.at * 360.0)
                val x = (cos(a) * radiusDp).toFloat()
                val y = (sin(a) * radiusDp).toFloat()
                Box(Modifier.offset(x.dp, y.dp), contentAlignment = Alignment.Center) {
                    Text(ri.icon, fontSize = iconSize.sp, modifier = Modifier.alpha(if (ri.done) 0.35f else 1f))
                    if (ri.done) Text("✓", fontSize = (iconSize * 0.6f).sp, color = OkGreen, fontWeight = FontWeight.Black, modifier = Modifier.offset((iconSize * 0.45f).dp, (iconSize * 0.35f).dp))
                }
            }
        }
        center()
    }
}
