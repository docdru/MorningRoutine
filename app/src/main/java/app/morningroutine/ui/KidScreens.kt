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
import java.time.Duration

interface KidActions {
    fun done(stepId: String)
    fun notYet(stepId: String)
    fun out()
    fun skipWake()
    fun stop()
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
        if (ui.demo && ui.phase != Phase.DONE) StopTest(Modifier.align(Alignment.TopStart), dark = ui.phase == Phase.WAKE, onClick = actions::stop)
    }
}

/** Only in the test routine: a plain ✕ that ends it straight away. */
@Composable
private fun StopTest(modifier: Modifier, dark: Boolean, onClick: () -> Unit) {
    Box(
        modifier
            .padding(12.dp)
            .size(56.dp)
            .clip(CircleShape)
            .background((if (dark) Color.White else Ink).copy(alpha = 0.12f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text("✕", fontSize = 26.sp, color = if (dark) Color.White else Ink) }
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

private fun rimFor(ui: RoutineUi): List<RimIcon> {
    val p = ui.plan ?: return emptyList()
    return p.steps.map {
        RimIcon(it.step.icon, Duration.between(it.start, p.leave).seconds / 60.0, it.step.id in ui.done)
    }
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
            TimerDisc(ui.secondsLeft, Modifier.alpha(0.9f), rim = rimFor(ui))
        }
    }
}

@Composable
private fun RunScreen(ui: RoutineUi, actions: KidActions) {
    val cur = ui.current
    Row(
        Modifier.fillMaxSize().background(Cream).padding(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1.25f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            TimerDisc(ui.secondsLeft, Modifier.fillMaxHeight(0.98f), rim = rimFor(ui)) {
                if (cur != null) {
                    val pulse = rememberInfiniteTransition(label = "pulse")
                    val sc by pulse.animateFloat(1f, 1.08f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "s")
                    Box(
                        Modifier.size(150.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.92f))
                            .clickable { actions.done(cur.step.id) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            cur.step.icon, fontSize = 92.sp, modifier = Modifier.scale(sc)
                                .alpha(if (cur.step.id in ui.done) 0.4f else 1f),
                        )
                    }
                }
            }
        }
        Column(
            Modifier.weight(1f).fillMaxHeight(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val minutes = ((ui.secondsLeft + 59) / 60)
            Text("$minutes", fontSize = 170.sp, fontWeight = FontWeight.Black, color = DiscRed, lineHeight = 170.sp)
            Text("⏱", fontSize = 34.sp, color = Ink.copy(alpha = 0.4f))
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                ui.plan?.steps?.take(ui.currentIndex.coerceAtLeast(0))?.forEach { ps ->
                    Box(contentAlignment = Alignment.BottomEnd) {
                        Text(ps.step.icon, fontSize = 34.sp, modifier = Modifier.alpha(if (ps.step.id in ui.done) 0.55f else 0.25f))
                        if (ps.step.id in ui.done) Text("✓", fontSize = 18.sp, color = OkGreen, fontWeight = FontWeight.Black)
                    }
                }
                if (ui.upcoming.isNotEmpty()) {
                    Text("›", fontSize = 40.sp, color = Ink.copy(alpha = 0.3f))
                    ui.upcoming.forEach { Text(it.step.icon, fontSize = 44.sp, modifier = Modifier.alpha(0.6f)) }
                }
            }
        }
    }
}

@Composable
private fun AskScreen(ui: RoutineUi, actions: KidActions) {
    val step = ui.plan?.steps?.firstOrNull { it.step.id == ui.askStepId }?.step ?: return
    Box(Modifier.fillMaxSize().background(Cream)) {
        Box(Modifier.align(Alignment.TopStart).padding(20.dp).size(150.dp)) {
            TimerDisc(ui.secondsLeft, Modifier.fillMaxSize(), showTicks = false)
        }
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(step.icon, fontSize = 120.sp)
                Text("?", fontSize = 110.sp, fontWeight = FontWeight.Black, color = Ink.copy(alpha = 0.7f))
            }
            Text(stringResource(R.string.ask_small), fontSize = 16.sp, color = Ink.copy(alpha = 0.45f))
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(64.dp)) {
                BigButton("✓", OkGreen) { actions.done(step.id) }
                BigButton("🕐", NotYetAmber) { actions.notYet(step.id) }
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
