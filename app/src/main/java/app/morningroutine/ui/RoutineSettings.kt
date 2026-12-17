package app.morningroutine.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.morningroutine.R
import app.morningroutine.data.DayPlan
import app.morningroutine.data.LIBRARY_QUESTIONS
import app.morningroutine.data.LIBRARY_STEPS
import app.morningroutine.data.Planner
import app.morningroutine.data.Question
import app.morningroutine.data.SLICE_COLORS
import app.morningroutine.data.STEP_ICONS
import app.morningroutine.data.Settings
import app.morningroutine.data.Step
import app.morningroutine.data.WAKE_COLOR
import app.morningroutine.data.colorArgb
import app.morningroutine.data.hhmm
import app.morningroutine.voice.Kinds
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle

private val Paper = Color(0xFFF1EADF)

private fun LocalDateTime.hm() = (hour * 60 + minute).hhmm()

/** The next routine morning (or the next weekday if none is planned), to draw the routine with real times. */
private fun samplePlan(s: Settings): DayPlan? {
    Planner.nextWake(LocalDateTime.now().minusHours(3), s)?.let { return it }
    var d = LocalDate.now()
    repeat(7) {
        Planner.plan(d, s, ignoreOff = true)?.let { return it }
        d = d.plusDays(1)
    }
    return null
}

/**
 * The morning as one coloured bar: the wake-up slice, then every slice by its length. Tall line =
 * the slice is announced, short marks = reminders, dots = questions.
 */
@Composable
fun RoutineBar(s: Settings, plan: DayPlan, selectedId: String? = null, height: Int = 60, onSelect: ((String) -> Unit)? = null) {
    val firstStart = plan.steps.firstOrNull()?.start ?: plan.leave
    val wakeMin = Duration.between(plan.wake, firstStart).toMinutes()
    Row(
        Modifier.fillMaxWidth().height(height.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (wakeMin > 0) {
            Box(
                Modifier.weight(wakeMin.toFloat()).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(Color(WAKE_COLOR)).padding(start = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) { Text("☀️ $wakeMin'", fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Clip) }
        }
        plan.steps.forEach { ps ->
            val st = ps.step
            val mins = Duration.between(ps.start, ps.end).seconds / 60f
            if (mins <= 0f) return@forEach
            val index = s.steps.indexOfFirst { it.id == st.id }.coerceAtLeast(0)
            val selected = st.id == selectedId
            var m = Modifier.weight(mins).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(Color(st.colorArgb(index)))
            if (selected) m = m.border(3.dp, Ink, RoundedCornerShape(12.dp))
            if (onSelect != null) m = m.clickable { onSelect(st.id) }
            Box(m, contentAlignment = Alignment.CenterStart) {
                val fr = Planner.reminderFractions(st.reminders, s.reminderSpacing)
                val qs = st.questions.filter { it.enabled }.map { (it.atMinute / mins).coerceIn(0f, 0.98f) }
                Canvas(Modifier.fillMaxWidth().fillMaxHeight()) {
                    drawLine(Ink, Offset(2f, 0f), Offset(2f, size.height), strokeWidth = 5f)
                    fr.forEach { f ->
                        val x = size.width * f.toFloat()
                        drawLine(Ink, Offset(x, size.height * 0.62f), Offset(x, size.height), strokeWidth = 5f)
                    }
                    qs.forEach { f ->
                        val c = Offset(size.width * f + 6f, size.height * 0.28f)
                        drawCircle(Color.White, 8f, c)
                        drawCircle(Ink, 8f, c, style = Stroke(width = 4f))
                    }
                }
                Text("${st.icon} ${mins.toInt()}'", Modifier.padding(start = 8.dp), fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Clip)
            }
        }
    }
}

/** Routine settings laid out like the click dummy: bar on top, one row per slice, editor on the right. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoutineTab(s: Settings, update: ((Settings) -> Settings) -> Unit) {
    var selId by remember { mutableStateOf(s.steps.firstOrNull()?.id) }
    val selIndex = s.steps.indexOfFirst { it.id == selId }.let { if (it < 0) 0 else it }
    val sel = s.steps.getOrNull(selIndex)
    val plan = samplePlan(s)

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (plan != null) stringResource(R.string.routine_sample, dayName(plan.date.dayOfWeek.value), plan.wake.hm(), plan.leave.hm()) else "",
            Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 18.sp,
        )
        Text(stringResource(R.string.reminder_spacing), color = Ink)
        Chip(stringResource(R.string.spacing_even), s.reminderSpacing == "even") { update { it.copy(reminderSpacing = "even") } }
        Chip(stringResource(R.string.spacing_log), s.reminderSpacing != "even") { update { it.copy(reminderSpacing = "log") } }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.clock_style), color = Ink)
        Chip(stringResource(R.string.clock_slices), s.clockStyle != "timer") { update { it.copy(clockStyle = "slices") } }
        Chip(stringResource(R.string.clock_timer), s.clockStyle == "timer") { update { it.copy(clockStyle = "timer") } }
    }
    if (plan != null) RoutineBar(s, plan, sel?.id) { selId = it }
    Hint(stringResource(R.string.routine_bar_hint))

    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1.2f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            WakeRow(s, plan, update)
            s.steps.forEachIndexed { index, step ->
                key(step.id) { SliceRow(s, step, index, step.id == sel?.id, update) { selId = step.id } }
            }
            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("🚪", fontSize = 22.sp)
                Text(stringResource(R.string.routine_leave_at), color = Ink.copy(alpha = 0.7f), modifier = Modifier.weight(1f))
                Button(onClick = {
                    val id = "custom-" + System.currentTimeMillis()
                    update { st -> st.copy(steps = st.steps.dropLast(1) + Step(id, "🎒", minutes = 5) + st.steps.takeLast(1)) }
                    selId = id
                }) { Text("+ " + stringResource(R.string.add_step)) }
            }
        }
        Column(Modifier.weight(1f)) {
            if (sel != null) SliceEditor(s, sel, selIndex, update)
        }
    }
    RoutineQuestionsCard(s, update)
}

@Composable
private fun RowBox(selected: Boolean, onClick: (() -> Unit)?, content: @Composable () -> Unit) {
    var m = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White)
        .border(3.dp, if (selected) Ink else Color.White, RoundedCornerShape(18.dp))
    if (onClick != null) m = m.clickable(onClick = onClick)
    Box(m.padding(horizontal = 10.dp, vertical = 8.dp)) { content() }
}

@Composable
private fun Tile(icon: String, color: Color) {
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(color), contentAlignment = Alignment.Center) {
        Text(icon, fontSize = 26.sp)
    }
}

/** Small round "–" / "+" stepper for the slice rows. */
@Composable
private fun MiniStepper(value: Int, range: IntRange, suffix: String, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SquareButton("–") { onChange((value - 1).coerceIn(range)) }
        Text("$value$suffix", Modifier.width(64.dp), fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        SquareButton("+") { onChange((value + 1).coerceIn(range)) }
    }
}

@Composable
private fun SquareButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Paper).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink) }
}

/** The wake-up slice: from wake time until the first slice. Its length comes from the Week tab. */
@Composable
private fun WakeRow(s: Settings, plan: DayPlan?, update: ((Settings) -> Settings) -> Unit) {
    val first = plan?.steps?.firstOrNull()?.start ?: plan?.leave
    val mins = if (plan != null && first != null) Duration.between(plan.wake, first).toMinutes() else 0
    RowBox(false, null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.width(36.dp))
            Tile("☀️", Color(WAKE_COLOR))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.wake_slice), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink)
                Text(stringResource(R.string.wake_slice_detail, mins), fontSize = 13.sp, color = Ink.copy(alpha = 0.6f))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.wake_sound), fontSize = 12.sp, color = Ink.copy(alpha = 0.6f))
                MiniStepper(s.wakeSceneMinutes, 0..30, "'") { v -> update { it.copy(wakeSceneMinutes = v) } }
            }
        }
    }
}

@Composable
private fun SliceRow(s: Settings, step: Step, index: Int, selected: Boolean, update: ((Settings) -> Settings) -> Unit, onSelect: () -> Unit) {
    fun put(n: Step) = update { st -> st.copy(steps = st.steps.map { if (it.id == step.id) n else it }) }
    fun move(by: Int) = update { st ->
        val list = st.steps.toMutableList()
        val a = list.indexOfFirst { it.id == step.id }
        val b = a + by
        if (a < 0 || b !in list.indices) st else st.copy(steps = list.also { java.util.Collections.swap(it, a, b) })
    }
    RowBox(selected, onSelect) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.width(36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("▲", Modifier.clickable(enabled = index > 0) { move(-1) }.padding(4.dp), color = Ink.copy(alpha = if (index > 0) 1f else 0.2f))
                Text("▼", Modifier.clickable(enabled = index < s.steps.lastIndex) { move(1) }.padding(4.dp), color = Ink.copy(alpha = if (index < s.steps.lastIndex) 1f else 0.2f))
            }
            Box(Modifier.clip(RoundedCornerShape(14.dp)).background(if (step.enabled) Color.Transparent else Color.White)) {
                Tile(step.icon, Color(step.colorArgb(index)).copy(alpha = if (step.enabled) 1f else 0.35f))
            }
            Column(Modifier.weight(1f)) {
                Text(stepName(step), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink.copy(alpha = if (step.enabled) 1f else 0.45f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val extras = buildList {
                    if (step.weekdays.isNotEmpty()) add(step.weekdays.sorted().joinToString(" ") { dayName(it, TextStyle.SHORT) })
                    if (step.questions.isNotEmpty()) add("${step.questions.size}?")
                    if (!step.enabled) add("off")
                }
                if (extras.isNotEmpty()) Text(extras.joinToString(" · "), fontSize = 13.sp, color = Ink.copy(alpha = 0.6f), maxLines = 1)
            }
            MiniStepper(step.minutes, 1..60, "'") { put(step.copy(minutes = it)) }
            MiniStepper(step.reminders, 0..6, "×") { put(step.copy(reminders = it)) }
        }
    }
}

/** Everything about one slice, on the right. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SliceEditor(s: Settings, step: Step, index: Int, update: ((Settings) -> Settings) -> Unit) {
    val voice = rememberVoice()
    val scope = rememberCoroutineScope()
    fun put(n: Step) = update { st -> st.copy(steps = st.steps.map { if (it.id == step.id) n else it }) }
    SectionCard("${step.icon}  ${stepName(step)}") {
        if (step.id !in LIBRARY_STEPS) {
            OutlinedTextField(step.label, { put(step.copy(label = it)) }, label = { Text(stringResource(R.string.step_label)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        LabeledRow(stringResource(R.string.step_on)) { Switch(step.enabled, { put(step.copy(enabled = it)) }) }
        Text(stringResource(R.string.step_color), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SLICE_COLORS.forEach { hex ->
                val selected = step.colorArgb(index) == hex.toLong(16)
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(Color(hex.toLong(16)))
                        .border(if (selected) 3.dp else 1.dp, if (selected) Ink else Paper, CircleShape)
                        .clickable { put(step.copy(color = hex)) },
                )
            }
        }
        Text(stringResource(R.string.step_icon), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            STEP_ICONS.forEach { ic ->
                val selected = ic == step.icon
                Box(
                    Modifier.size(46.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (selected) Color(step.colorArgb(index)) else Paper)
                        .border(if (selected) 3.dp else 0.dp, Ink, RoundedCornerShape(12.dp))
                        .clickable { put(step.copy(icon = ic)) },
                    contentAlignment = Alignment.Center,
                ) { Text(ic, fontSize = 24.sp) }
            }
        }

        Text(stringResource(R.string.step_questions), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        step.questions.forEach { q ->
            fun putQ(n: Question) = put(step.copy(questions = step.questions.map { if (it.id == q.id) n else it }))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconPicker(q.icon) { putQ(q.copy(icon = it)) }
                Text(questionName(q), Modifier.weight(1f), maxLines = 2)
                MiniStepper(q.atMinute, 0..maxOf(0, step.minutes - 1), "'") { putQ(q.copy(atMinute = it)) }
                TextButton(onClick = { put(step.copy(questions = step.questions.filter { it.id != q.id })) }) { Text("✕") }
            }
            if (LIBRARY_QUESTIONS.none { it.id == q.id }) {
                OutlinedTextField(q.text, { putQ(q.copy(text = it)) }, label = { Text(stringResource(R.string.question_text)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
        var addOpen by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { addOpen = true }) { Text("+ " + stringResource(R.string.add_question)) }
            DropdownMenu(addOpen, { addOpen = false }) {
                LIBRARY_QUESTIONS.filter { lq -> step.questions.none { it.id == lq.id } }.forEach { lq ->
                    DropdownMenuItem(text = { Text(lq.icon + "  " + questionName(lq)) }, onClick = {
                        put(step.copy(questions = step.questions + lq.copy(atMinute = step.minutes / 2)))
                        addOpen = false
                    })
                }
                DropdownMenuItem(text = { Text("🙋  " + stringResource(R.string.question_custom)) }, onClick = {
                    put(step.copy(questions = step.questions + Question("custom-" + System.currentTimeMillis(), "🙋", atMinute = step.minutes / 2)))
                    addOpen = false
                })
            }
        }

        Text(stringResource(R.string.slice_says), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        val says = buildList {
            add(0.0 to (stringResource(R.string.says_start) to "🔔 " + stepName(step)))
            Planner.reminderFractions(step.reminders, s.reminderSpacing).forEach { f ->
                val at = step.minutes * f
                add(at to (stringResource(R.string.says_after, "%.1f".format(at).removeSuffix(".0").removeSuffix(",0")) to "🔔 " + stepName(step)))
            }
            step.questions.filter { it.enabled }.forEach { q ->
                add(q.atMinute.toDouble() to (stringResource(R.string.says_after, q.atMinute.toString()) to q.icon + " " + questionName(q)))
            }
            if (step.checkBackAfter in 1 until step.minutes) {
                add(step.checkBackAfter.toDouble() to (stringResource(R.string.says_after, step.checkBackAfter.toString()) to step.icon + " ?"))
            }
        }.sortedBy { it.first }
        says.forEach { (_, p) ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(p.first, Modifier.width(110.dp), fontSize = 14.sp, color = Ink.copy(alpha = 0.6f))
                Text(p.second, fontSize = 14.sp, color = Ink)
            }
        }
        if (voice.hasLines(step.id, Kinds.REMINDER)) {
            OutlinedButton(onClick = { scope.launch { voice.say(step.id, Kinds.REMINDER) } }) { Text("▶ " + stringResource(R.string.preview)) }
        }

        LabeledRow(stringResource(R.string.step_checkback)) {
            Stepper(step.checkBackAfter, 0..30, " min") { put(step.copy(checkBackAfter = it)) }
        }
        Text(stringResource(R.string.step_days), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        FlowRow {
            Chip(stringResource(R.string.every_day), step.weekdays.isEmpty()) { put(step.copy(weekdays = emptySet())) }
            for (d in 1..7) {
                Chip(dayName(d, TextStyle.SHORT), d in step.weekdays) {
                    put(step.copy(weekdays = if (d in step.weekdays) step.weekdays - d else step.weekdays + d))
                }
            }
        }
        if (step.id !in LIBRARY_STEPS) {
            TextButton(onClick = { update { st -> st.copy(steps = st.steps.filter { it.id != step.id }) } }) {
                Text(stringResource(R.string.delete))
            }
        }
    }
}
