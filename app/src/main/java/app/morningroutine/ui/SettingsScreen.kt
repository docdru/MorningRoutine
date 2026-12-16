package app.morningroutine.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.morningroutine.PinScreen
import app.morningroutine.R
import app.morningroutine.RoutineControl
import app.morningroutine.data.HolidayImport
import app.morningroutine.data.LIBRARY_STEPS
import app.morningroutine.data.OffReason
import app.morningroutine.data.OneOff
import app.morningroutine.data.Planner
import app.morningroutine.data.STEP_ICONS
import app.morningroutine.data.Settings
import app.morningroutine.data.Step
import app.morningroutine.data.Question
import app.morningroutine.data.LIBRARY_QUESTIONS
import app.morningroutine.data.SLICE_COLORS
import app.morningroutine.data.colorArgb
import app.morningroutine.data.Store
import app.morningroutine.data.hhmm
import app.morningroutine.sound.Tones
import app.morningroutine.voice.Kinds
import app.morningroutine.voice.VOICE_LANGUAGES
import app.morningroutine.voice.Voice
import app.morningroutine.web.WebServer
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

enum class Tab(val label: Int, val icon: String) {
    WEEK(R.string.tab_week, "📅"),
    STEPS(R.string.tab_steps, "🪥"),
    PREVIEW(R.string.tab_preview, "👀"),
    CALENDAR(R.string.tab_calendar, "🏖"),
    REWARDS(R.string.tab_rewards, "⭐"),
    SOUND(R.string.tab_sound, "🔊"),
    LANGUAGE(R.string.tab_language, "🌐"),
    REMOTE(R.string.tab_remote, "💻"),
    SETUP(R.string.tab_setup, "✅"),
    UPDATE(R.string.tab_update, "⬇️"),
    PIN(R.string.tab_pin, "🔒"),
}

@Composable
fun SettingsScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val s by store.settings.collectAsState()
    var tab by remember { mutableStateOf(Tab.WEEK) }
    val update: ((Settings) -> Settings) -> Unit = { store.update(it) }

    Row(Modifier.fillMaxSize().background(Color(0xFFF3EEE4)).safeDrawingPadding()) {
        Column(
            Modifier.width(210.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(stringResource(R.string.settings_title), fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(8.dp))
            Tab.entries.forEach { t ->
                val sel = t == tab
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (sel) Color.White else Color.Transparent)
                        .clickable { tab = t }.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t.icon, fontSize = 20.sp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(t.label), fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
            Spacer(Modifier.height(12.dp))
            Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.close)) }
        }
        Column(
            Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp),
        ) {
            RunningRoutineCard()
            if (tab != Tab.UPDATE) UpdateBanner()
            when (tab) {
                Tab.WEEK -> WeekTab(s, update)
                Tab.STEPS -> StepsTab(s, update)
                Tab.PREVIEW -> PreviewTab(s)
                Tab.CALENDAR -> CalendarTab(s, update)
                Tab.REWARDS -> RewardsTab(s, update)
                Tab.SOUND -> SoundTab(s, update)
                Tab.LANGUAGE -> LanguageTab(s, update)
                Tab.REMOTE -> RemoteTab(s, update)
                Tab.SETUP -> SetupContent(firstRun = false)
                Tab.UPDATE -> UpdateTab()
                Tab.PIN -> PinTab(s, update)
            }
        }
    }
}

/** Shown on every tab while a routine is on screen, so a parent can end it. */
@Composable
private fun RunningRoutineCard() {
    val ctx = LocalContext.current
    var running by remember { mutableStateOf(RoutineControl.isRunning) }
    if (!running) return
    SectionCard(stringResource(R.string.routine_running)) {
        Hint(stringResource(R.string.stop_routine_hint))
        Button(onClick = { RoutineControl.stop(ctx); running = false }) { Text(stringResource(R.string.stop_routine)) }
    }
}

/** The routine for each of the next seven days, step by step, as the kid will see it. */
@Composable
private fun PreviewTab(s: Settings) {
    Hint(stringResource(R.string.preview_hint))
    Spacer(Modifier.height(8.dp))
    val today = LocalDate.now()
    for (i in 0L..6L) {
        val date = today.plusDays(i)
        val reason = Planner.offReason(date, s)
        val title = dayName(date.dayOfWeek.value) + " · " + date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        SectionCard(title) {
            val offText = when (reason) {
                OffReason.NONE -> null
                OffReason.WEEKDAY_OFF -> stringResource(R.string.off_weekday)
                OffReason.SKIPPED -> stringResource(R.string.off_skipped)
                OffReason.SCHOOL_HOLIDAY -> stringResource(R.string.off_school) + " " + (Planner.schoolHoliday(date, s)?.name ?: "")
                OffReason.PUBLIC_HOLIDAY -> stringResource(R.string.off_public) + " " + (Planner.publicHolidayName(date) ?: "")
            }
            if (offText != null) Text(offText, fontWeight = FontWeight.SemiBold)
            // On holidays and skipped days, still show the usual routine, faded.
            val plan = Planner.plan(date, s, ignoreOff = true) ?: return@SectionCard
            val alpha = if (offText == null) 1f else 0.45f
            fun t(d: java.time.LocalDateTime) = (d.hour * 60 + d.minute).hhmm()
            val rows = buildList {
                add(Triple(t(plan.wake), "☀️", stringResource(R.string.wake)))
                plan.steps.forEach { ps ->
                    val mins = java.time.Duration.between(ps.start, ps.end).toMinutes()
                    add(Triple(t(ps.start), ps.step.icon, stepName(ps.step) + " · " + stringResource(R.string.preview_minutes, mins)))
                }
                add(Triple(t(plan.leave), "🚪", stringResource(R.string.leave)))
            }
            rows.forEach { (time, icon, label) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(time, Modifier.width(64.dp), fontWeight = FontWeight.SemiBold, color = Ink.copy(alpha = alpha))
                    Text(icon, Modifier.width(40.dp), fontSize = 22.sp, color = Ink.copy(alpha = alpha))
                    Text(label, color = Ink.copy(alpha = alpha))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

fun dayName(d: Int, style: TextStyle = TextStyle.FULL): String =
    DayOfWeek.of(d).getDisplayName(style, Locale.getDefault())

@Composable
private fun WeekTab(s: Settings, update: ((Settings) -> Settings) -> Unit) {
    SectionCard(stringResource(R.string.week_title)) {
        Hint(stringResource(R.string.week_hint))
        Row(Modifier.fillMaxWidth()) {
            Text("", Modifier.weight(1.4f))
            Text(stringResource(R.string.wake), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.leave), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.extras), Modifier.weight(1.2f), fontWeight = FontWeight.SemiBold)
        }
        for (d in 1..7) {
            val day = s.week[d] ?: return@SectionCard
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1.4f), verticalAlignment = Alignment.CenterVertically) {
                    Switch(day.enabled, { on -> update { it.copy(week = it.week + (d to day.copy(enabled = on))) } })
                    Spacer(Modifier.width(8.dp))
                    Text(dayName(d))
                }
                Box(Modifier.weight(1f)) {
                    TimeButton(day.wake, day.enabled) { v -> update { it.copy(week = it.week + (d to day.copy(wake = v))) } }
                }
                Box(Modifier.weight(1f)) {
                    TimeButton(day.leave, day.enabled) { v -> update { it.copy(week = it.week + (d to day.copy(leave = v))) } }
                }
                val extras = s.steps.filter { it.enabled && d in it.weekdays }.joinToString(" ") { it.icon }
                Text(extras, Modifier.weight(1.2f), fontSize = 22.sp)
            }
        }
    }
}

@Composable
fun stepName(step: Step): String {
    if (step.label.isNotBlank()) return step.label
    val res = when (step.id) {
        "dressed" -> R.string.step_dressed
        "breakfast" -> R.string.step_breakfast
        "teeth" -> R.string.step_teeth
        "znueni" -> R.string.step_znueni
        "shoes" -> R.string.step_shoes
        "door" -> R.string.step_door
        "swim" -> R.string.step_swim
        else -> R.string.step_custom
    }
    return stringResource(res)
}

@Composable
private fun IconPicker(icon: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text(icon, fontSize = 24.sp) }
        DropdownMenu(open, { open = false }) {
            STEP_ICONS.chunked(5).forEach { row ->
                Row {
                    row.forEach { ic ->
                        DropdownMenuItem(text = { Text(ic, fontSize = 26.sp) }, onClick = { onPick(ic); open = false })
                    }
                }
            }
        }
    }
}

@Composable
fun questionName(q: Question): String = when (q.id) {
    "underwear" -> stringResource(R.string.q_underwear)
    "snackbox" -> stringResource(R.string.q_snackbox)
    "bag" -> stringResource(R.string.q_bag)
    else -> q.text.ifBlank { stringResource(R.string.question_custom) }
}

/** Questions not tied to a slice: asked at a set time before leaving, e.g. "Fresh underwear?". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoutineQuestionsCard(s: Settings, update: ((Settings) -> Settings) -> Unit) {
    val voice = rememberVoice()
    val scope = rememberCoroutineScope()
    SectionCard("🙋  " + stringResource(R.string.routine_questions)) {
        Hint(stringResource(R.string.routine_questions_hint))
        s.questions.forEach { q ->
            fun putQ(n: Question) = update { st -> st.copy(questions = st.questions.map { if (it.id == q.id) n else it }) }
            key(q.id) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconPicker(q.icon) { putQ(q.copy(icon = it)) }
                    Text(questionName(q), Modifier.weight(1f))
                    if (voice.hasLines("q_${q.id}", Kinds.CHECKBACK)) {
                        TextButton(onClick = { scope.launch { voice.say("q_${q.id}", Kinds.CHECKBACK) } }) { Text("▶") }
                    }
                    TextButton(onClick = { update { st -> st.copy(questions = st.questions.filter { it.id != q.id }) } }) { Text("✕") }
                }
                if (LIBRARY_QUESTIONS.none { it.id == q.id }) {
                    OutlinedTextField(q.text, { putQ(q.copy(text = it)) }, label = { Text(stringResource(R.string.question_text)) }, singleLine = true)
                }
                LabeledRow(stringResource(R.string.question_minutes_before)) {
                    Stepper(q.minutesBefore, 0..120, " min") { putQ(q.copy(minutesBefore = it)) }
                }
                FlowRow {
                    Chip(stringResource(R.string.every_day), q.weekdays.isEmpty()) { putQ(q.copy(weekdays = emptySet())) }
                    for (d in 1..7) {
                        Chip(dayName(d, TextStyle.SHORT), d in q.weekdays) {
                            putQ(q.copy(weekdays = if (d in q.weekdays) q.weekdays - d else q.weekdays + d))
                        }
                    }
                }
            }
        }
        var addOpen by remember { mutableStateOf(false) }
        Box {
            Button(onClick = { addOpen = true }) { Text("+ " + stringResource(R.string.add_question)) }
            DropdownMenu(addOpen, { addOpen = false }) {
                LIBRARY_QUESTIONS.filter { lq -> s.questions.none { it.id == lq.id } }.forEach { lq ->
                    DropdownMenuItem(text = { Text(lq.icon + "  " + questionName(lq)) }, onClick = {
                        update { st -> st.copy(questions = st.questions + lq.copy(minutesBefore = 15)) }
                        addOpen = false
                    })
                }
                DropdownMenuItem(text = { Text("🙋  " + stringResource(R.string.question_custom)) }, onClick = {
                    update { st -> st.copy(questions = st.questions + Question("custom-" + System.currentTimeMillis(), "🙋", minutesBefore = 15)) }
                    addOpen = false
                })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepsTab(s: Settings, update: ((Settings) -> Settings) -> Unit) {
    val voice = rememberVoice()
    val scope = rememberCoroutineScope()
    Hint(stringResource(R.string.steps_hint))
    val everyDay = s.steps.filter { it.enabled && it.weekdays.isEmpty() }.sumOf { it.minutes }
    Text(stringResource(R.string.routine_total, everyDay), fontWeight = FontWeight.SemiBold)
    LabeledRow(stringResource(R.string.reminder_spacing)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(stringResource(R.string.spacing_log), s.reminderSpacing != "even") { update { it.copy(reminderSpacing = "log") } }
            Chip(stringResource(R.string.spacing_even), s.reminderSpacing == "even") { update { it.copy(reminderSpacing = "even") } }
        }
    }
    RoutineQuestionsCard(s, update)
    s.steps.forEachIndexed { index, step ->
        fun put(n: Step) = update { st -> st.copy(steps = st.steps.map { if (it.id == step.id) n else it }) }
        fun move(by: Int) = update { st ->
            val list = st.steps.toMutableList()
            val a = list.indexOfFirst { it.id == step.id }
            val b = a + by
            if (a < 0 || b !in list.indices) st else st.copy(steps = list.also { java.util.Collections.swap(it, a, b) })
        }
        val sliceColor = Color(step.colorArgb(index))
        key(step.id) {
            SectionCard("${step.icon}  ${stepName(step)}") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(sliceColor))
                    OutlinedButton(onClick = { move(-1) }, enabled = index > 0) { Text("▲") }
                    OutlinedButton(onClick = { move(1) }, enabled = index < s.steps.lastIndex) { Text("▼") }
                }
                LabeledRow(stringResource(R.string.step_on)) { Switch(step.enabled, { put(step.copy(enabled = it)) }) }
                LabeledRow(stringResource(R.string.step_icon)) { IconPicker(step.icon) { put(step.copy(icon = it)) } }
                if (step.id !in LIBRARY_STEPS) {
                    OutlinedTextField(step.label, { put(step.copy(label = it)) }, label = { Text(stringResource(R.string.step_label)) }, singleLine = true)
                }
                LabeledRow(stringResource(R.string.step_minutes)) {
                    Stepper(step.minutes, 1..60, " min") { put(step.copy(minutes = it)) }
                }
                LabeledRow(stringResource(R.string.step_reminders)) {
                    Stepper(step.reminders, 0..6, "×") { put(step.copy(reminders = it)) }
                }
                LabeledRow(stringResource(R.string.step_checkback)) {
                    Stepper(step.checkBackAfter, 0..30, " min") { put(step.copy(checkBackAfter = it)) }
                }
                Text(stringResource(R.string.step_color), fontSize = 14.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SLICE_COLORS.forEach { hex ->
                        val selected = step.colorArgb(index) == hex.toLong(16)
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).background(Color(hex.toLong(16)))
                                .border(if (selected) 3.dp else 0.dp, Ink, CircleShape)
                                .clickable { put(step.copy(color = hex)) },
                        )
                    }
                }
                Text(stringResource(R.string.step_questions), fontSize = 14.sp)
                step.questions.forEach { q ->
                    fun putQ(n: Question) = put(step.copy(questions = step.questions.map { if (it.id == q.id) n else it }))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconPicker(q.icon) { putQ(q.copy(icon = it)) }
                        Text(questionName(q), Modifier.weight(1f))
                        Stepper(q.atMinute, 0..maxOf(0, step.minutes - 1), " min") { putQ(q.copy(atMinute = it)) }
                        if (voice.hasLines("q_${q.id}", Kinds.CHECKBACK)) {
                            TextButton(onClick = { scope.launch { voice.say("q_${q.id}", Kinds.CHECKBACK) } }) { Text("▶") }
                        }
                        TextButton(onClick = { put(step.copy(questions = step.questions.filter { it.id != q.id })) }) { Text("✕") }
                    }
                    if (LIBRARY_QUESTIONS.none { it.id == q.id }) {
                        OutlinedTextField(q.text, { putQ(q.copy(text = it)) }, label = { Text(stringResource(R.string.question_text)) }, singleLine = true)
                    }
                }
                var addOpen by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { addOpen = true }) { Text("+ " + stringResource(R.string.add_question)) }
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
                Text(stringResource(R.string.step_days), fontSize = 14.sp)
                FlowRow {
                    Chip(stringResource(R.string.every_day), step.weekdays.isEmpty()) { put(step.copy(weekdays = emptySet())) }
                    for (d in 1..7) {
                        Chip(dayName(d, TextStyle.SHORT), d in step.weekdays) {
                            put(step.copy(weekdays = if (d in step.weekdays) step.weekdays - d else step.weekdays + d))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (voice.hasLines(step.id, Kinds.REMINDER)) {
                        OutlinedButton(onClick = { scope.launch { voice.say(step.id, Kinds.REMINDER) } }) { Text("▶ " + stringResource(R.string.preview)) }
                    }
                    if (step.id !in LIBRARY_STEPS) {
                        TextButton(onClick = { update { st -> st.copy(steps = st.steps.filter { it.id != step.id }) } }) {
                            Text(stringResource(R.string.delete))
                        }
                    }
                }
            }
        }
    }
    Button(onClick = {
        update { st -> st.copy(steps = st.steps.dropLast(1) + Step("custom-" + System.currentTimeMillis(), "🎒", minutes = 5, label = "") + st.steps.takeLast(1)) }
    }) { Text("+ " + stringResource(R.string.add_step)) }
    Hint(stringResource(R.string.custom_step_hint))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CalendarTab(s: Settings, update: ((Settings) -> Settings) -> Unit) {
    val ctx = LocalContext.current
    val tomorrow = LocalDate.now().plusDays(1)
    fun setOneOff(date: LocalDate, o: OneOff?) = update { st ->
        st.copy(oneOffs = st.oneOffs.filter { it.date != date.toString() } + listOfNotNull(o))
    }

    @Composable
    fun reasonText(r: OffReason, date: LocalDate): String = when (r) {
        OffReason.NONE -> Planner.plan(date, s)?.let { "☀️ ${(it.wake.hour * 60 + it.wake.minute).hhmm()} → 🚪 ${(it.leave.hour * 60 + it.leave.minute).hhmm()}" } ?: ""
        OffReason.WEEKDAY_OFF -> stringResource(R.string.off_weekday)
        OffReason.SKIPPED -> stringResource(R.string.off_skipped)
        OffReason.SCHOOL_HOLIDAY -> stringResource(R.string.off_school) + " " + (Planner.schoolHoliday(date, s)?.name ?: "")
        OffReason.PUBLIC_HOLIDAY -> stringResource(R.string.off_public) + " " + (Planner.publicHolidayName(date) ?: "")
    }

    SectionCard(stringResource(R.string.tomorrow) + " · " + dayName(tomorrow.dayOfWeek.value) + " " + tomorrow) {
        val r = Planner.offReason(tomorrow, s)
        Text(reasonText(r, tomorrow), fontSize = 18.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (r == OffReason.NONE) {
                OutlinedButton(onClick = { setOneOff(tomorrow, OneOff(tomorrow.toString(), "skip")) }) { Text(stringResource(R.string.skip_tomorrow)) }
                val base = s.week[tomorrow.dayOfWeek.value]
                OutlinedButton(onClick = {
                    android.app.TimePickerDialog(ctx, { _, h, m ->
                        setOneOff(tomorrow, OneOff(tomorrow.toString(), "leave", wake = base?.wake, leave = h * 60 + m))
                    }, (base?.leave ?: 470) / 60, (base?.leave ?: 470) % 60, true).show()
                }) { Text(stringResource(R.string.leave_once)) }
            } else if (r != OffReason.SKIPPED) {
                OutlinedButton(onClick = {
                    val base = s.week[tomorrow.dayOfWeek.value] ?: s.week[1]
                    setOneOff(tomorrow, OneOff(tomorrow.toString(), "on", wake = base?.wake, leave = base?.leave))
                }) { Text(stringResource(R.string.turn_on_once)) }
            }
            if (s.oneOffs.any { it.date == tomorrow.toString() }) {
                TextButton(onClick = { setOneOff(tomorrow, null) }) { Text(stringResource(R.string.undo)) }
            }
        }
    }

    SectionCard(stringResource(R.string.special_days)) {
        Hint(stringResource(R.string.special_days_hint))
        s.oneOffs.sortedBy { it.date }.forEach { o ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                val what = when (o.kind) {
                    "skip" -> "⏸ " + stringResource(R.string.skip)
                    "on" -> "▶ " + stringResource(R.string.turn_on) + " ${o.wake?.hhmm() ?: ""}–${o.leave?.hhmm() ?: ""}"
                    else -> "🚪 ${o.leave?.hhmm() ?: ""}"
                }
                Text("${o.date}  $what", Modifier.weight(1f))
                TextButton(onClick = { update { st -> st.copy(oneOffs = st.oneOffs - o) } }) { Text("✕") }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { pickDate(ctx) { d -> setOneOff(d, OneOff(d.toString(), "skip")) } }) { Text("+ " + stringResource(R.string.skip_day)) }
            OutlinedButton(onClick = {
                pickDate(ctx) { d ->
                    val base = s.week[d.dayOfWeek.value] ?: s.week[1]
                    android.app.TimePickerDialog(ctx, { _, h, m ->
                        android.app.TimePickerDialog(ctx, { _, h2, m2 ->
                            setOneOff(d, OneOff(d.toString(), "on", wake = h * 60 + m, leave = h2 * 60 + m2))
                        }, (base?.leave ?: 470) / 60, (base?.leave ?: 470) % 60, true).apply { setTitle(R.string.leave) }.show()
                    }, (base?.wake ?: 420) / 60, (base?.wake ?: 420) % 60, true).apply { setTitle(R.string.wake) }.show()
                }
            }) { Text("+ " + stringResource(R.string.turn_on_day)) }
            OutlinedButton(onClick = {
                pickDate(ctx) { d ->
                    val base = s.week[d.dayOfWeek.value]
                    android.app.TimePickerDialog(ctx, { _, h, m ->
                        setOneOff(d, OneOff(d.toString(), "leave", wake = base?.wake, leave = h * 60 + m))
                    }, (base?.leave ?: 470) / 60, (base?.leave ?: 470) % 60, true).show()
                }
            }) { Text("+ " + stringResource(R.string.leave_once)) }
        }
    }

    HolidaysCard(s, update)
}

@Composable
private fun HolidaysCard(s: Settings, update: ((Settings) -> Settings) -> Unit) {
    val ctx = LocalContext.current
    var paste by remember { mutableStateOf("") }
    val importMsg = stringResource(R.string.import_result)
    val importNone = stringResource(R.string.import_none)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val res = runCatching {
            ctx.contentResolver.openInputStream(uri)!!.use { HolidayImport.fromXlsx(it, s.municipality) }
        }.getOrNull()
        if (res == null || res.ranges.isEmpty()) {
            Toast.makeText(ctx, importNone.format(s.municipality), Toast.LENGTH_LONG).show()
        } else {
            update { st -> st.copy(schoolHolidays = (st.schoolHolidays + res.ranges).distinctBy { it.from to it.to }.sortedBy { it.from }) }
            Toast.makeText(ctx, importMsg.format(res.ranges.size), Toast.LENGTH_LONG).show()
        }
    }
    SectionCard(stringResource(R.string.holidays)) {
        OutlinedTextField(s.municipality, { v -> update { it.copy(municipality = v) } }, label = { Text(stringResource(R.string.municipality)) }, singleLine = true)
        LabeledRow(stringResource(R.string.school_holidays_off)) { Switch(s.holidaysEnabled, { v -> update { it.copy(holidaysEnabled = v) } }) }
        LabeledRow(stringResource(R.string.public_holidays_off)) { Switch(s.publicHolidaysEnabled, { v -> update { it.copy(publicHolidaysEnabled = v) } }) }
        Hint(stringResource(R.string.holidays_hint))
        Button(onClick = {
            picker.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/octet-stream", "*/*"))
        }) { Text(stringResource(R.string.import_xlsx)) }
        OutlinedTextField(
            paste, { paste = it }, label = { Text(stringResource(R.string.paste_ranges)) },
            placeholder = { Text("Herbstferien 05.10.2026 - 16.10.2026") }, minLines = 2, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(onClick = {
            val r = HolidayImport.fromText(paste)
            if (r.isNotEmpty()) {
                update { st -> st.copy(schoolHolidays = (st.schoolHolidays + r).distinctBy { it.from to it.to }.sortedBy { it.from }) }
                paste = ""
            }
        }) { Text(stringResource(R.string.add)) }
        s.schoolHolidays.forEach { h ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(h.enabled, { v -> update { st -> st.copy(schoolHolidays = st.schoolHolidays.map { if (it == h) h.copy(enabled = v) else it }) } })
                Text("${h.from} – ${h.to}  ${h.name}", Modifier.weight(1f))
                TextButton(onClick = { update { st -> st.copy(schoolHolidays = st.schoolHolidays - h) } }) { Text("✕") }
            }
        }
    }
}

@Composable
private fun RewardsTab(s: Settings, update: ((Settings) -> Settings) -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val r by store.rewards.collectAsState()
    SectionCard(stringResource(R.string.rewards)) {
        Hint(stringResource(R.string.rewards_hint))
        LabeledRow(stringResource(R.string.star_goal)) { Stepper(s.starGoal, 1..30, " ⭐") { v -> update { it.copy(starGoal = v) } } }
        LabeledRow(stringResource(R.string.treat_icon)) {
            Row {
                listOf("🎁", "🍦", "🎬", "🏊", "🎲", "🍕", "🎡", "📖").forEach { ic ->
                    Chip(ic, s.treatIcon == ic) { update { it.copy(treatIcon = ic) } }
                }
            }
        }
        Text(stringResource(R.string.stars_status, r.stars, r.streak, r.bestStreak))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { store.updateRewards { it.copy(stars = it.stars + 1) } }) { Text("+1 ⭐") }
            OutlinedButton(onClick = { store.updateRewards { it.copy(stars = (it.stars - 1).coerceAtLeast(0)) } }) { Text("−1 ⭐") }
            TextButton(onClick = { store.updateRewards { it.copy(stars = 0, streak = 0) } }) { Text(stringResource(R.string.reset)) }
        }
        Hint(stringResource(R.string.phase2_hint))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SoundTab(s: Settings, update: ((Settings) -> Settings) -> Unit) {
    val ctx = LocalContext.current
    val voice = rememberVoice()
    val scope = rememberCoroutineScope()
    SectionCard(stringResource(R.string.volume)) {
        Hint(stringResource(R.string.volume_hint))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(s.volumePercent / 100f, { v -> update { it.copy(volumePercent = (v * 100).toInt()) } }, Modifier.weight(1f))
            Text("${s.volumePercent}%", Modifier.width(64.dp))
            OutlinedButton(onClick = {
                val am = ctx.getSystemService(android.media.AudioManager::class.java)
                val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_ALARM)
                val before = am.getStreamVolume(android.media.AudioManager.STREAM_ALARM)
                runCatching { am.setStreamVolume(android.media.AudioManager.STREAM_ALARM, (max * s.volumePercent / 100).coerceAtLeast(1), 0) }
                scope.launch {
                    voice.say("teeth", Kinds.REMINDER)
                    runCatching { am.setStreamVolume(android.media.AudioManager.STREAM_ALARM, before, 0) }
                }
            }) { Text("▶") }
        }
    }
    SectionCard(stringResource(R.string.wake_scene)) {
        LabeledRow(stringResource(R.string.wake_scene_minutes)) { Stepper(s.wakeSceneMinutes, 0..30, " min") { v -> update { it.copy(wakeSceneMinutes = v) } } }
        OutlinedButton(onClick = { scope.launch { Tones.wakePhrase(0, 0.25); Tones.wakePhrase(1, 0.25) } }) { Text("▶ " + stringResource(R.string.preview)) }
    }
    SectionCard(stringResource(R.string.voice_langs)) {
        Hint(stringResource(R.string.voice_langs_hint))
        FlowRow {
            VOICE_LANGUAGES.forEach { l ->
                Chip(langName(l), l in s.voiceLanguages) {
                    update { st ->
                        val n = if (l in st.voiceLanguages) st.voiceLanguages - l else st.voiceLanguages + l
                        st.copy(voiceLanguages = n.ifEmpty { setOf(l) })
                    }
                }
            }
        }
        LabeledRow(stringResource(R.string.mix_random)) { Switch(s.mixLanguages, { v -> update { it.copy(mixLanguages = v) } }) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VOICE_LANGUAGES.forEach { l ->
                OutlinedButton(onClick = {
                    scope.launch { voice.pick(LIBRARY_STEPS.random(), Kinds.REMINDER, l)?.let { voice.preview(it) } }
                }) { Text("▶ " + langName(l)) }
            }
        }
        Hint(stringResource(R.string.audio_status, voice.audioCount(), voice.lineCount()))
    }
    SectionCard(stringResource(R.string.checkback)) {
        LabeledRow(stringResource(R.string.checkback_repeat)) { Stepper(s.checkBackRepeatMinutes, 1..10, " min") { v -> update { it.copy(checkBackRepeatMinutes = v) } } }
        LabeledRow(stringResource(R.string.checkback_max)) { Stepper(s.checkBackMaxRepeats, 0..5, "×") { v -> update { it.copy(checkBackMaxRepeats = v) } } }
        LabeledRow(stringResource(R.string.late_max)) { Stepper(s.lateMaxMinutes, 5..60, " min", step = 5) { v -> update { it.copy(lateMaxMinutes = v) } } }
    }
}

@Composable
fun langName(l: String) = when (l) {
    "en" -> "English"
    "de" -> "Deutsch"
    "gsw" -> "Züritüütsch"
    "el" -> "Ελληνικά"
    else -> stringResource(R.string.system_default)
}

@Composable
private fun LanguageTab(s: Settings, update: ((Settings) -> Settings) -> Unit) {
    SectionCard(stringResource(R.string.ui_language)) {
        listOf("", "en", "de", "el").forEach { l ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { update { it.copy(uiLanguage = l) } }) {
                RadioButton(s.uiLanguage == l, { update { it.copy(uiLanguage = l) } })
                Text(langName(l))
            }
        }
        Hint(stringResource(R.string.ui_language_hint))
    }
}

@Composable
private fun RemoteTab(s: Settings, update: ((Settings) -> Settings) -> Unit) {
    val ctx = LocalContext.current
    SectionCard(stringResource(R.string.remote)) {
        Hint(stringResource(R.string.remote_hint))
        LabeledRow(stringResource(R.string.remote_on)) { Switch(s.webServerEnabled, { v -> update { it.copy(webServerEnabled = v) } }) }
        if (s.webServerEnabled) {
            val url = WebServer.url(ctx, s.webServerPort)
            Text(url ?: stringResource(R.string.no_wifi), fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Hint(stringResource(R.string.remote_pin_hint))
        }
    }
}

@Composable
private fun PinTab(s: Settings, update: ((Settings) -> Settings) -> Unit) {
    var first by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    if (saved) {
        SectionCard(stringResource(R.string.tab_pin)) { Text(stringResource(R.string.pin_saved)) }
        return
    }
    Box(Modifier.height(620.dp)) {
        key(first) {
            PinScreen(
                title = stringResource(if (first == null) R.string.pin_new else R.string.pin_repeat),
                check = { pin ->
                    val f = first
                    if (f == null) { first = pin; true } else if (f == pin) { update { it.copy(pin = pin) }; saved = true; true } else false
                },
                onOk = {}, onCancel = { first = null },
            )
        }
    }
}

@Composable
fun rememberVoice(): Voice {
    val ctx = LocalContext.current
    val voice = remember { Voice(ctx) }
    DisposableEffect(voice) { onDispose { voice.shutdown() } }
    return voice
}
