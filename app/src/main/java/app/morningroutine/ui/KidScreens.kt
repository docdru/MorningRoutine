package app.morningroutine.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.morningroutine.Phase
import app.morningroutine.R
import app.morningroutine.RoutineUi
import app.morningroutine.data.WAKE_COLOR
import app.morningroutine.data.colorArgb
import app.morningroutine.data.clockArc
import app.morningroutine.data.clockPosition
import app.morningroutine.data.clockWindowStart
import java.time.Duration

interface KidActions {
    fun done(stepId: String)
    fun notYet(stepId: String)
    fun out()
    fun skipWake()
    fun stop()
    /** Test run only. */
    fun setSpeed(x: Int)
    fun skipAhead()
    fun openSettings()
}

@Composable
fun KidScreen(ui: RoutineUi, actions: KidActions) {
    Box(Modifier.fillMaxSize()) {
        when (ui.phase) {
            Phase.WAKE -> WakeScene(ui, actions)
            Phase.RUN -> RunScreen(ui, actions)
            Phase.ASK -> AskScreen(ui, actions)
            Phase.LATE -> LateScreen(ui, actions)
            Phase.STAR -> StarScreen(ui)
            Phase.DONE -> ByeScreen()
        }
        Gear(Modifier.align(Alignment.TopEnd), dark = ui.phase == Phase.WAKE, onLongPress = actions::openSettings)
        if (ui.demo && ui.phase != Phase.DONE) TestControls(Modifier.align(Alignment.TopStart), ui, dark = ui.phase == Phase.WAKE, actions)
    }
}

/** Only in the test routine: ✕ ends it, the speeds make time run faster, ⏭ jumps to the next slice or question. */
@Composable
private fun TestControls(modifier: Modifier, ui: RoutineUi, dark: Boolean, actions: KidActions) {
    val fg = if (dark) Color.White else Ink
    @Composable
    fun Pill(label: String, selected: Boolean = false, onClick: () -> Unit) = Box(
        Modifier
            .height(52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(if (selected) fg else fg.copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (selected) (if (dark) Ink else Color.White) else fg) }
    Row(modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Pill("✕", onClick = actions::stop)
        listOf(1, 10, 30, 60).forEach { x -> Pill("$x×", ui.speed == x) { actions.setSpeed(x) } }
        Pill("⏭", onClick = actions::skipAhead)
    }
}

/** A small, faint gear. Long-press opens the PIN screen; a tap does nothing. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Gear(modifier: Modifier, dark: Boolean = false, onLongPress: () -> Unit) {
    Box(
        modifier
            .padding(12.dp)
            .size(44.dp)
            .clip(CircleShape)
            .combinedClickable(onClick = {}, onLongClick = onLongPress),
        contentAlignment = Alignment.Center,
    ) { Text("⚙", fontSize = 22.sp, color = (if (dark) Color.White else Ink).copy(alpha = 0.25f)) }
}

/**
 * The slices on the real clock face: a sun slice from wake time to the first step, then one slice
 * per step. A slice outside the hour shown stays in the list, empty, so indices match the plan.
 */
private fun slicesFor(ui: RoutineUi): List<DiscSlice> {
    val p = ui.plan ?: return emptyList()
    fun slice(icon: String, color: Color, from: java.time.LocalDateTime, to: java.time.LocalDateTime): DiscSlice {
        val arc = clockArc(from, to, p) ?: return DiscSlice(icon, color, 0f, 0f)
        return DiscSlice(icon, color, arc.first, arc.second)
    }
    val first = p.steps.firstOrNull()?.start ?: p.leave
    val wake = slice("☀️", Color(WAKE_COLOR), p.wake, first)
    return listOf(wake) + p.steps.mapIndexed { i, ps -> slice(ps.step.icon, Color(ps.step.colorArgb(i)), ps.start, ps.end) }
}

@Composable
private fun WakeScene(ui: RoutineUi, actions: KidActions) {
    val t = ui.wakeProgress
    val sky = Brush.verticalGradient(
        listOf(
            lerp(Color(0xFF141B3A), Color(0xFF6FA8DC), t),
            lerp(Color(0xFF3A2B5C), Color(0xFFFFC48C), t),
            lerp(Color(0xFF5C3A4F), Color(0xFFFFE6B0), t),
        )
    )
    Box(Modifier.fillMaxSize().background(sky).clickable { actions.skipWake() }) {
        Canvas(Modifier.fillMaxSize()) {
            val sunY = size.height * (0.95f - 0.55f * t)
            val sunC = Offset(size.width * 0.30f, sunY)
            drawCircle(Color(0x33FFD27A), size.height * 0.28f, sunC)
            drawCircle(Color(0x66FFC95A), size.height * 0.19f, sunC)
            drawCircle(Color(0xFFFFB938), size.height * 0.13f, sunC)
            // hills
            drawCircle(lerp(Color(0xFF1E2A28), Color(0xFF6DAA5C), t), size.width * 0.6f, Offset(size.width * 0.15f, size.height * 1.45f))
            drawCircle(lerp(Color(0xFF223330), Color(0xFF7FBF6A), t), size.width * 0.55f, Offset(size.width * 0.85f, size.height * 1.5f))
        }
        Box(Modifier.align(Alignment.CenterEnd).padding(end = 64.dp).fillMaxHeight(0.62f)) {
            RoutineClock(ui, Modifier.alpha(0.9f), at = ui.plan?.wake)
        }
    }
}

@Composable
private fun RunScreen(ui: RoutineUi, actions: KidActions) {
    Box(Modifier.fillMaxSize().background(Cream).padding(20.dp), contentAlignment = Alignment.Center) {
        RoutineClock(ui, Modifier.fillMaxHeight()) { CenterStep(ui, actions) }
    }
}

/**
 * The clock in the parent's chosen look: coloured slices, or the one-colour Time Timer with icons
 * where each step has to be finished. [center] goes in the middle of either.
 */
@Composable
private fun RoutineClock(
    ui: RoutineUi,
    modifier: Modifier,
    showIcons: Boolean = true,
    /** The time the clock shows; the wake scene shows the whole morning still ahead. */
    at: java.time.LocalDateTime? = null,
    center: @Composable () -> Unit = {},
) {
    val p = ui.plan
    if (p == null) {
        SliceDisc(emptyList(), clockPosition(ui.now), clockPosition(ui.now), modifier, showIcons = showIcons, center = center)
        return
    }
    val windowStart = clockWindowStart(p)
    val t = (at ?: ui.now).let { if (it.isBefore(windowStart)) windowStart else if (it.isAfter(p.leave)) p.leave else it }
    if (ui.clockStyle == "timer") {
        val left = Duration.between(t, p.leave).seconds / 3600f
        val rim = p.steps.filter { it.end.isAfter(it.start) && !it.end.isBefore(windowStart) }.map { ps ->
            RimIcon(ps.step.icon, clockPosition(ps.end), ps.step.id in ui.done)
        }
        TimerFace(clockPosition(t), left, rim, modifier, showIcons = showIcons, center = center)
    } else {
        // +1 for the wake-up slice in front; before the first step that one is current.
        SliceDisc(
            slicesFor(ui), clockPosition(t), clockPosition(windowStart), modifier,
            currentIndex = ui.currentIndex + 1, showIcons = showIcons, center = center,
        )
    }
}

/**
 * The step to do now, big in the middle of the clock (before the first step: the first one, faded).
 * A tap says "done".
 */
@Composable
private fun CenterStep(ui: RoutineUi, actions: KidActions) {
    val cur = ui.current
    val step = (cur ?: ui.plan?.steps?.firstOrNull())?.step ?: return
    val done = step.id in ui.done
    val pulse = rememberInfiniteTransition(label = "pulse")
    val sc by pulse.animateFloat(1f, 1.08f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "s")
    BoxWithConstraints(
        Modifier.fillMaxSize(0.32f).clip(CircleShape).background(Color.White.copy(alpha = 0.95f))
            .then(if (cur != null) Modifier.clickable { actions.done(cur.step.id) } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            step.icon, fontSize = (maxWidth.value * 0.55f).sp,
            modifier = Modifier.scale(if (cur != null && !done) sc else 1f).alpha(if (cur == null || done) 0.4f else 1f),
        )
    }
}

@Composable
private fun AskScreen(ui: RoutineUi, actions: KidActions) {
    val key = ui.askStepId ?: return
    val icon = ui.askIcon ?: return
    Box(Modifier.fillMaxSize().background(Cream)) {
        Box(Modifier.align(Alignment.TopStart).padding(20.dp).size(150.dp)) {
            RoutineClock(ui, Modifier.fillMaxSize(), showIcons = false)
        }
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(icon, fontSize = 120.sp)
                Text("?", fontSize = 110.sp, fontWeight = FontWeight.Black, color = Ink.copy(alpha = 0.7f))
            }
            Text(stringResource(R.string.ask_small), fontSize = 16.sp, color = Ink.copy(alpha = 0.45f))
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(64.dp)) {
                BigButton("✓", OkGreen) { actions.done(key) }
                BigButton("🕐", NotYetAmber) { actions.notYet(key) }
            }
        }
    }
}

@Composable
fun BigButton(label: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(width = 220.dp, height = 170.dp).clip(RoundedCornerShape(36.dp)).background(color).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = 96.sp, color = Color.White, fontWeight = FontWeight.Black) }
}

@Composable
private fun LateScreen(ui: RoutineUi, actions: KidActions) {
    val open = ui.plan?.steps?.filter { it.step.id !in ui.done && it.step.id != "door" }.orEmpty()
    Row(
        Modifier.fillMaxSize().background(LateOrange).padding(32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(300.dp).clip(CircleShape).background(Color.White).clickable { actions.out() },
                contentAlignment = Alignment.Center,
            ) { Text("🚪", fontSize = 170.sp) }
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            val late = (ui.secondsLate / 60).coerceAtLeast(0)
            Text("+$late", fontSize = 150.sp, fontWeight = FontWeight.Black, color = Color.White)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                open.takeLast(3).forEach {
                    Box(
                        Modifier.clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = 0.9f))
                            .clickable { actions.done(it.step.id) }.padding(12.dp),
                    ) { Text(it.step.icon, fontSize = 56.sp) }
                }
            }
        }
    }
}

@Composable
private fun StarScreen(ui: RoutineUi) {
    val pulse = rememberInfiniteTransition(label = "star")
    val sc by pulse.animateFloat(0.92f, 1.1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "sc")
    val goal = ui.starGoal.coerceAtLeast(1)
    val inRound = if (ui.treatEarned) goal else ui.stars % goal
    Column(
        Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0xFFFFF4C2), Color(0xFFFFD66B)))),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(if (ui.treatEarned) ui.treatIcon else "⭐", fontSize = 200.sp, modifier = Modifier.scale(sc))
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            repeat(goal) { i -> Text(if (i < inRound) "⭐" else "☆", fontSize = 48.sp, color = Ink.copy(alpha = 0.5f)) }
            Spacer(Modifier.width(12.dp))
            Text("→ ${ui.treatIcon}", fontSize = 48.sp)
        }
    }
}

@Composable
private fun ByeScreen() {
    Box(Modifier.fillMaxSize().background(Cream), contentAlignment = Alignment.Center) {
        Text("👋", fontSize = 200.sp)
    }
}
