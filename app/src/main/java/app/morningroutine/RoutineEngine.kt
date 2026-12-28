package app.morningroutine

import app.morningroutine.sound.VolumeMemory
import android.content.Context
import android.media.AudioManager
import app.morningroutine.data.DayPlan
import app.morningroutine.data.FinishedMorning
import app.morningroutine.data.PlannedStep
import app.morningroutine.data.Planner
import app.morningroutine.data.Question
import app.morningroutine.data.Settings
import app.morningroutine.data.Store
import app.morningroutine.sound.Tones
import app.morningroutine.voice.Kinds
import app.morningroutine.voice.Voice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDateTime

enum class Phase { WAKE, RUN, ASK, LATE, STAR, DONE }

data class RoutineUi(
    val phase: Phase = Phase.WAKE,
    val plan: DayPlan? = null,
    val now: LocalDateTime = LocalDateTime.now(),
    val currentIndex: Int = -1,
    val done: Set<String> = emptySet(),
    /** What is being asked: a step id (check-back) or a question key from [questionKey]. */
    val askStepId: String? = null,
    val secondsLeft: Long = 0,
    val secondsLate: Long = 0,
    val stars: Int = 0,
    val starGoal: Int = 5,
    val treatIcon: String = "🎁",
    val treatEarned: Boolean = false,
    val wakeProgress: Float = 0f,
    /** The parent's test run: shows a ✕ to stop it, and speed controls. */
    val demo: Boolean = false,
    /** Test run only: how many times faster than real time the routine runs. */
    val speed: Int = 1,
    /** "slices" or "timer", from [app.morningroutine.data.Settings.clockStyle]. */
    val clockStyle: String = "slices",
) {
    val current: PlannedStep? get() = plan?.steps?.getOrNull(currentIndex)
    val upcoming: List<PlannedStep> get() = plan?.steps?.drop(currentIndex + 1)?.take(2).orEmpty()

    /** The icon for what is being asked right now. */
    val askIcon: String? get() {
        val key = askStepId ?: return null
        plan?.steps?.forEach { ps ->
            if (ps.step.id == key) return ps.step.icon
            ps.step.questions.forEach { q -> if (questionKey(ps.step.id, q) == key) return q.icon }
        }
        plan?.questions?.forEach { pq -> if (questionKey(ROUTINE, pq.question) == key) return pq.question.icon }
        return null
    }
}

fun questionKey(stepId: String, q: Question) = "q:$stepId:${q.id}"

/** Stands in for the step id in the key of a question of the whole routine. */
const val ROUTINE = "routine"

/**
 * Drives one morning: wake scene, step reminders, check-back questions, running late and the
 * reward. Ticks once per second; all timing is derived from the wall clock so a paused screen
 * catches up correctly.
 */
class RoutineEngine(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val demo: Boolean,
) {
    private val store = Store.get(ctx)
    private val settings: Settings get() = store.settings.value
    private val voice = Voice(ctx)
    private val audio = ctx.getSystemService(AudioManager::class.java)
    /** Volumes before the routine, per stream, restored afterwards. */
    private val savedVolumes = mutableMapOf<Int, Int>()

    private val _ui = MutableStateFlow(RoutineUi())
    val ui: StateFlow<RoutineUi> = _ui.asStateFlow()

    private val announced = mutableSetOf<String>()
    /** Reminders already spoken, as "stepId#k". */
    private val reminded = mutableSetOf<String>()
    /** Question key → (sentence library key, text for the tablet voice). */
    private val questionVoice = mutableMapOf<String, Pair<String, String>>()
    private val askCount = mutableMapOf<String, Int>()
    private val nextAsk = mutableMapOf<String, LocalDateTime>()
    private var lateNext: LocalDateTime? = null
    private var wakeNudged = false
    private var wakeJob: Job? = null
    private var tickJob: Job? = null
    private var finishedAt: LocalDateTime? = null
    /** Steps and questions that the watch asks about. */
    private var watchAsks = emptySet<String>()
    var onFinished: (() -> Unit)? = null

    fun start() {
        val now = clock()
        val plan = if (demo) demoPlan(now) else Planner.current(now, settings) ?: Planner.plan(now.toLocalDate(), settings)
        if (plan == null || (!demo && RoutineControl.stoppedOn(ctx, plan.date))) {
            _ui.value = _ui.value.copy(phase = Phase.DONE)
            onFinished?.invoke()
            return
        }
        setRoutineVolume()
        val r = store.rewards.value
        _ui.value = RoutineUi(
            plan = plan, stars = r.stars, starGoal = settings.starGoal, treatIcon = settings.treatIcon, demo = demo,
            speed = speed, clockStyle = settings.clockStyle,
        )
        // Questions of the whole routine. If the screen opens late, ones whose time already passed
        // are still asked (one after the other), as long as it is before leave time.
        for (pq in plan.questions) {
            if (!now.isBefore(plan.leave)) continue
            val key = questionKey(ROUTINE, pq.question)
            questionVoice[key] = "q_${pq.question.id}" to pq.question.text
            nextAsk[key] = pq.at
        }
        // Steps whose time already passed when we start late (e.g. app opened mid-routine) are
        // announced only if they are the current one.
        tickJob = scope.launch {
            while (isActive) {
                tick()
                // Faster test runs tick more often, so nothing is skipped between two ticks.
                delay((1000 / speed).toLong().coerceIn(100, 1000))
            }
        }
    }

    private fun wakeSceneEnd(p: DayPlan): LocalDateTime {
        val minutes = settings.wakeSceneMinutes.toDouble()
        val end = p.wake.plusSeconds((minutes * 60).toLong())
        val first = p.steps.firstOrNull()?.start
        return if (first != null && first.isBefore(end)) first else end
    }

    private fun tick() {
        val s = _ui.value
        val p = s.plan ?: return
        val now = clock()
        if (savedVolumes.isNotEmpty()) routineStreams.forEach(::enforceVolume)
        if (s.phase == Phase.STAR || s.phase == Phase.DONE) {
            val f = finishedAt
            if (f != null && Duration.between(f, now).seconds > 90) end()
            _ui.value = s.copy(now = now)
            return
        }
        val secondsLeft = Duration.between(now, p.leave).seconds
        var next = s.copy(now = now, secondsLeft = secondsLeft.coerceAtLeast(0))

        // Wake scene
        val sceneEnd = wakeSceneEnd(p)
        if (now.isBefore(sceneEnd) && s.phase == Phase.WAKE) {
            val total = Duration.between(p.wake, sceneEnd).seconds.coerceAtLeast(1)
            next = next.copy(wakeProgress = (Duration.between(p.wake, now).seconds.toFloat() / total).coerceIn(0f, 1f))
            if (wakeJob == null) startWakeScene()
            _ui.value = next
            return
        }
        if (s.phase == Phase.WAKE) {
            stopWakeScene()
            next = next.copy(phase = Phase.RUN)
        }

        // The wake-up slice is quiet after its gentle sound, until a short nudge just before the
        // first slice starts (1 minute before, or halfway through the quiet part if that is shorter).
        val firstStart = p.steps.firstOrNull { it.end.isAfter(it.start) }?.start
        if (!wakeNudged && firstStart != null) {
            val quiet = Duration.between(sceneEnd, firstStart).seconds
            val nudgeAt = firstStart.minusSeconds(minOf(60L, quiet / 2))
            if (quiet >= 20 && !now.isBefore(nudgeAt) && now.isBefore(firstStart)) {
                wakeNudged = true
                speak { Tones.wakePhrase(0, 0.25); voice.say("wake", Kinds.REMINDER, chime = false) }
            } else if (!now.isBefore(firstStart)) wakeNudged = true
        }

        // Running late
        if (secondsLeft <= 0) {
            val late = -secondsLeft
            if (late > settings.lateMaxMinutes * 60L) { end(); return }
            next = next.copy(phase = if (next.phase == Phase.ASK) Phase.ASK else Phase.LATE, secondsLate = late)
            val ln = lateNext
            if (next.phase == Phase.LATE && (ln == null || !now.isBefore(ln))) {
                lateNext = now.plusMinutes(2)
                speak { Tones.knock(); voice.say("late", Kinds.REMINDER, chime = false) }
            }
            _ui.value = next
            return
        }

        // Current step = last step whose start time has passed.
        val idx = p.steps.indexOfLast { !now.isBefore(it.start) && it.end.isAfter(it.start) }
        next = next.copy(currentIndex = idx)
        val cur = p.steps.getOrNull(idx)
        if (cur != null && cur.step.id !in announced) {
            announced += cur.step.id
            // Don't replay old reminders if the screen was opened late, only the current one.
            if (Duration.between(cur.start, now).seconds < 120 || announced.size == 1) {
                speak { voice.say(cur.step.id, Kinds.REMINDER, fallbackText = cur.step.label) }
            }
            if (cur.step.checkBackAfter > 0) nextAsk[cur.step.id] = cur.start.plusSeconds(scaled(cur.step.checkBackAfter))
            for (q in cur.step.questions) {
                if (!q.enabled) continue
                val key = questionKey(cur.step.id, q)
                questionVoice[key] = "q_${q.id}" to q.text
                val at = cur.start.plusSeconds(scaled(q.atMinute))
                // Keep the question inside its slice, so it comes before the next slice starts.
                val latest = cur.end.minusSeconds(20)
                nextAsk[key] = when {
                    at.isBefore(cur.end) -> at
                    latest.isAfter(cur.start) -> latest
                    else -> cur.start
                }
            }
        }

        // Extra reminders spread over the current slice.
        if (cur != null && cur.step.id !in next.done) {
            val len = Duration.between(cur.start, cur.end).seconds
            Planner.reminderFractions(cur.step.reminders, settings.reminderSpacing).forEachIndexed { k, f ->
                val key = "${cur.step.id}#$k"
                val at = cur.start.plusSeconds((len * f).toLong())
                if (key !in reminded && !now.isBefore(at)) {
                    reminded += key
                    // Only fresh ones: opening the screen late doesn't replay a backlog.
                    if (Duration.between(at, now).seconds < 60 && next.phase != Phase.ASK) {
                        speak { voice.say(cur.step.id, Kinds.REMINDER, fallbackText = cur.step.label) }
                    }
                }
            }
        }

        // Check-back questions (for any step not yet done, the current one first). While the watch asks,
        // they stay due here, in case it gets out of reach.
        if (next.phase != Phase.ASK) {
            val due = nextAsk.entries
                .filter { (key, t) -> key !in next.done && key !in watchAsks && !now.isBefore(t) }
                .minByOrNull { it.value }?.key
            if (due != null) {
                nextAsk.remove(due)
                askCount[due] = (askCount[due] ?: 0) + 1
                next = next.copy(phase = Phase.ASK, askStepId = due)
                speak { say(due, Kinds.CHECKBACK) }
            }
        }
        _ui.value = next
    }

    /** Reminders, questions and answers queued or playing; cancelled when the kid is out. */
    private val speech = mutableListOf<Job>()

    private fun speak(block: suspend CoroutineScope.() -> Unit) {
        speech.removeAll { it.isCompleted }
        speech += scope.launch(block = block)
    }

    private fun stopSpeech() {
        speech.forEach { it.cancel() }
        speech.clear()
        voice.stop()
    }

    /** Speaks a line for a step or a question key. */
    private suspend fun say(key: String, kind: String, chime: Boolean = true) {
        val q = questionVoice[key]
        when {
            q == null -> voice.say(key, kind, chime)
            kind == Kinds.CHECKBACK || voice.hasLines(q.first, kind) -> voice.say(q.first, kind, chime, fallbackText = q.second)
            // A custom question has no recorded "not yet" or "well done": a short sound is enough.
            else -> if (chime) Tones.chime()
        }
    }

    private fun scaled(minutes: Int): Long = minutes * 60L

    // ---- Time. A real morning runs on the wall clock; the test run on a clock that can run
    // faster and jump ahead, so a parent can watch a whole routine in a few minutes.
    private var speed = if (demo) 10 else 1
    private var realBase = System.nanoTime()
    private var virtualBase = LocalDateTime.now()

    private fun clock(): LocalDateTime =
        if (!demo) LocalDateTime.now()
        else virtualBase.plusNanos((System.nanoTime() - realBase) * speed)

    private fun rebase(to: LocalDateTime = clock()) {
        virtualBase = to
        realBase = System.nanoTime()
    }

    /** Test run: change how fast time passes. */
    fun setSpeed(x: Int) {
        if (!demo) return
        rebase()
        speed = x.coerceIn(1, 120)
        _ui.value = _ui.value.copy(speed = speed)
    }

    /** Test run: jump to just before the next slice (or the next question, if one comes first). */
    fun skipAhead() {
        if (!demo) return
        val p = _ui.value.plan ?: return
        if (_ui.value.phase == Phase.ASK) return
        val now = clock()
        val nextSlice = p.steps.map { it.start }.firstOrNull { it.isAfter(now) } ?: p.leave
        val nextQuestion = nextAsk.values.filter { it.isAfter(now) }.minOrNull()
        val target = listOfNotNull(nextSlice, nextQuestion).min()
        if (_ui.value.phase == Phase.WAKE) skipWakeScene()
        rebase(maxOf(now, target.minusSeconds(2)))
    }

    /** Kid tapped ✓ on the question, or the step icon. */
    fun markDone(stepId: String) {
        val s = _ui.value
        if (stepId in s.done) return
        nextAsk.remove(stepId)
        val back = if (s.secondsLeft <= 0) Phase.LATE else Phase.RUN
        _ui.value = s.copy(done = s.done + stepId, phase = if (s.phase == Phase.ASK) back else s.phase, askStepId = null)
        if (stepId == "door") {
            finish()
            return
        }
        if (!demo) s.plan?.let { ServerSync.get(ctx).tapped(it.date, stepId) }
        speak { say(stepId, Kinds.WELLDONE, chime = false) }
    }

    /** Kid tapped the clock ("not yet"). */
    fun notYet(stepId: String) {
        val s = _ui.value
        val asked = askCount[stepId] ?: 0
        if (asked < settings.checkBackMaxRepeats) {
            nextAsk[stepId] = clock().plusMinutes(settings.checkBackRepeatMinutes.toLong())
        }
        val back = if (s.secondsLeft <= 0) Phase.LATE else Phase.RUN
        _ui.value = s.copy(phase = back, askStepId = null)
        speak { say(stepId, Kinds.NOTYET, chime = false) }
    }

    /** What was tapped on the watch needs no second tap here. Null = nothing is known (any more). */
    fun sharedMorning(m: Morning?) {
        val s = _ui.value
        if (demo) return
        if (m == null || s.plan?.date != m.day) {
            watchAsks = emptySet()
            return
        }
        watchAsks = m.watchAsks
        if (s.phase == Phase.STAR || s.phase == Phase.DONE) return
        if (m.finished) {
            RoutineControl.markFinished(ctx, m.day)
            end()
            return
        }
        // The door ends the morning, see above. It is never just a step that is done.
        val new = m.done - s.done - "door"
        if (new.isEmpty()) return
        if (s.phase == Phase.ASK && s.askStepId in new) {
            stopSpeech()
            _ui.value = s.copy(done = s.done + new, phase = if (s.secondsLeft <= 0) Phase.LATE else Phase.RUN, askStepId = null)
        } else _ui.value = s.copy(done = s.done + new)
    }

    /** Out the door. A star if it happened before leave time. */
    fun finish() {
        val s = _ui.value
        val p = s.plan ?: return
        if (s.phase == Phase.STAR || s.phase == Phase.DONE) return
        stopWakeScene()
        stopSpeech()
        finishedAt = clock()
        // Out of the door: this morning is over. Without this, closing the reward screen brought
        // the routine back from the home screen (still inside the leave + late window), and it
        // went on with reminders and "running late" knocks after the kid had left.
        if (!demo) RoutineControl.markFinished(ctx, p.date)
        val onTime = !clock().isAfter(p.leave)
        if (onTime && !demo) {
            val today = p.date.toString()
            store.updateRewards { r ->
                if (r.lastStarDate == today) r else {
                    val consecutive = r.lastRoutineDate.isNotEmpty() && r.lastStarDate == r.lastRoutineDate
                    val streak = if (consecutive) r.streak + 1 else 1
                    r.copy(
                        stars = r.stars + 1, streak = streak, bestStreak = maxOf(streak, r.bestStreak),
                        lastStarDate = today, lastRoutineDate = today, history = (r.history + today).takeLast(60),
                    )
                }
            }
        } else if (!demo) {
            store.updateRewards { it.copy(lastRoutineDate = p.date.toString(), streak = 0) }
        }
        if (!demo) {
            val at = clock()
            ServerSync.get(ctx).report(FinishedMorning(p.date.toString(), onTime, at.hour * 60 + at.minute))
        }
        val stars = if (demo && onTime) store.rewards.value.stars + 1 else store.rewards.value.stars
        val goal = settings.starGoal.coerceAtLeast(1)
        _ui.value = s.copy(
            phase = if (onTime) Phase.STAR else Phase.DONE,
            stars = stars,
            treatEarned = onTime && stars > 0 && stars % goal == 0,
        )
        speak {
            if (onTime) {
                Tones.fanfare()
                voice.say("star", Kinds.WELLDONE, chime = false)
            } else voice.say("door", Kinds.WELLDONE, chime = false)
        }
    }

    private fun startWakeScene() {
        wakeJob = scope.launch {
            var i = 0
            voice.say("wake", Kinds.REMINDER, chime = false)
            while (isActive) {
                val gain = (0.08 + 0.04 * i).coerceAtMost(0.3)
                Tones.wakePhrase(i, gain)
                i++
                delay(6000)
            }
        }
    }

    fun skipWakeScene() {
        stopWakeScene()
        _ui.value = _ui.value.copy(phase = Phase.RUN)
    }

    private fun stopWakeScene() {
        wakeJob?.cancel()
        wakeJob = null
    }

    // The routine's sounds use the alarm stream; media is set too, in case a device routes
    // speech or tones there. Both are held at the configured level for the whole routine
    // (re-applied every tick if someone changes them) and restored at the end.
    private val routineStreams = listOf(AudioManager.STREAM_ALARM, AudioManager.STREAM_MUSIC)

    private fun target(stream: Int): Int {
        val max = audio.getStreamMaxVolume(stream)
        val min = audio.getStreamMinVolume(stream)
        return (max * settings.volumePercent / 100.0).toInt().coerceIn(maxOf(1, min), max)
    }

    private fun setRoutineVolume() {
        for (stream in routineStreams) {
            if (stream !in savedVolumes) savedVolumes[stream] = audio.getStreamVolume(stream)
            enforceVolume(stream)
        }
        VolumeMemory.save(ctx, savedVolumes)
    }

    private fun enforceVolume(stream: Int) {
        val t = target(stream)
        if (audio.getStreamVolume(stream) != t) {
            runCatching { audio.setStreamVolume(stream, t, 0) }
                .onFailure { android.util.Log.w("RoutineEngine", "Cannot set volume of stream $stream", it) }
        }
    }

    private fun restoreVolume() {
        if (savedVolumes.isEmpty()) return
        for ((stream, v) in savedVolumes) runCatching { audio.setStreamVolume(stream, v, 0) }
        savedVolumes.clear()
        VolumeMemory.clear(ctx)
    }

    fun end() {
        if (_ui.value.phase != Phase.STAR) _ui.value = _ui.value.copy(phase = Phase.DONE)
        tickJob?.cancel()
        stopWakeScene()
        stopSpeech()
        restoreVolume()
        onFinished?.invoke()
    }

    fun release() {
        tickJob?.cancel()
        stopWakeScene()
        restoreVolume()
        voice.shutdown()
    }

    /**
     * The test run: the real routine of today (or the next routine day), with its real slice
     * lengths, moved so that it wakes now. It runs on the faster test clock.
     */
    private fun demoPlan(now: LocalDateTime): DayPlan {
        var d = now.toLocalDate()
        repeat(8) {
            Planner.plan(d, settings, ignoreOff = true)?.let { return Planner.shifted(it, now) }
            d = d.plusDays(1)
        }
        // Every weekday is off: a routine of the slices alone, leaving when they are done.
        val steps = settings.steps.filter { it.enabled && it.weekdays.isEmpty() }
        val leave = now.plusMinutes(steps.sumOf { it.minutes.coerceAtLeast(1) }.toLong().coerceAtLeast(1))
        return DayPlan(now.toLocalDate(), now, leave, Planner.slices(steps, leave, now))
    }
}
