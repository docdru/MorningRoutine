"""A child's routine and its calendar rules.

The fields are the ones of the tablet app's ``Settings`` (app/…/data/Settings.kt), with the same
names in JSON, so the tablet can take the routine over as it is. What belongs to one tablet
(PIN, volume, menu language) is not here. The rules are the ones of ``Planner.kt``: a change
there needs the same change here, with a test on both sides.

Times are minutes after midnight, dates are yyyy-MM-dd, weekdays 1 = Monday to 7 = Sunday.
"""

from dataclasses import dataclass, field
from datetime import date, timedelta
from itertools import pairwise
from typing import Annotated, Literal, Self

from pydantic import BaseModel, ConfigDict, Field, model_validator
from pydantic.alias_generators import to_camel

MAX_STEPS_A_DAY = 12  # what the watch can show
MAX_QUESTIONS_A_DAY = 8

SLICE_COLORS = (
    "FFB79CF0",
    "FFF59A4A",
    "FF6DB3F2",
    "FF8BD16A",
    "FF4CC9B0",
    "FFF2766B",
    "FFF48FB1",
    "FFF5C542",
)

Minute = Annotated[int, Field(ge=0, le=1439)]
Weekday = Annotated[int, Field(ge=1, le=7)]
Weekdays = Annotated[list[Weekday], Field(max_length=7)]
Text = Annotated[str, Field(max_length=200)]
Icon = Annotated[str, Field(min_length=1, max_length=16)]
Id = Annotated[str, Field(min_length=1, max_length=64)]


class _Model(BaseModel):
    # Unknown fields come from a newer tablet app; dropping them is better than refusing.
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True, extra="ignore")


class DaySchedule(_Model):
    enabled: bool = True
    wake: Minute = 420
    leave: Minute = 470


class Question(_Model):
    id: Id
    icon: Icon
    at_minute: Annotated[int, Field(ge=0, le=240)] = 1
    text: Text = ""
    enabled: bool = True
    minutes_before: Annotated[int, Field(ge=0, le=720)] = 0
    weekdays: Weekdays = []


class Step(_Model):
    id: Id
    icon: Icon
    enabled: bool = True
    check_back_after: Annotated[int, Field(ge=0, le=120)] = 0
    weekdays: Weekdays = []
    label: Text = ""
    minutes: Annotated[int, Field(ge=0, le=120)] = 5  # 0 counts as 1, as on the tablet
    reminders: Annotated[int, Field(ge=0, le=10)] = 0
    color: Annotated[str, Field(pattern="^([0-9A-Fa-f]{8})?$")] = ""
    questions: Annotated[list[Question], Field(max_length=20)] = []


class Extra(_Model):
    """A routine for another time of the day, or a checklist. Only the watch has them."""

    id: Id
    name: Text = ""  # for the parents
    kind: Literal["routine", "checklist"] = "routine"
    enabled: bool = True
    weekdays: Weekdays = []
    on_days_off: bool = False  # also on holidays and skipped days
    start: Minute = 960  # of a checklist; a routine begins with its first step
    end: Annotated[int, Field(ge=1, le=1439)] = 1080  # the last step of a routine ends here
    remind_every: Annotated[int, Field(ge=0, le=120)] = 0  # minutes, for a checklist; 0 = never
    steps: Annotated[list[Step], Field(max_length=MAX_STEPS_A_DAY)] = []

    @model_validator(mode="after")
    def _times(self) -> Self:
        if self.span()[0] >= self.end:
            raise ValueError("ends before it starts")
        return self

    def active(self) -> list[Step]:
        return [s for s in self.steps if s.enabled]

    def length(self) -> int:
        """Minutes of a timed routine's steps."""
        return max(1, sum(max(1, s.minutes) for s in self.active()))

    def span(self) -> tuple[int, int]:
        if self.kind == "checklist":
            return self.start, self.end
        return max(0, self.end - self.length()), self.end

    def runs_on(self, weekday: int) -> bool:
        return (
            self.enabled and bool(self.active()) and (not self.weekdays or weekday in self.weekdays)
        )


class DateRange(_Model):
    from_: Annotated[date, Field(alias="from")]
    to: date
    name: Text = ""
    enabled: bool = True


class OneOff(_Model):
    date: date
    kind: Literal["skip", "on", "leave"]
    wake: Minute | None = None
    leave: Minute | None = None


def default_week() -> dict[int, DaySchedule]:
    return {d: DaySchedule(enabled=d <= 5, leave=465 if d == 3 else 470) for d in range(1, 8)}


def default_steps() -> list[Step]:
    def step(id_: str, icon: str, minutes: int, reminders: int, ask: int, **more: object) -> Step:
        return Step.model_validate(
            {"id": id_, "icon": icon, "minutes": minutes, "reminders": reminders}
            | {"checkBackAfter": ask}
            | more
        )

    def ask(id_: str, icon: str, at: int) -> list[dict[str, object]]:
        return [{"id": id_, "icon": icon, "atMinute": at}]

    return [
        step("dressed", "👕", 10, 1, 8, questions=ask("underwear", "🩲", 3)),
        step("breakfast", "🥣", 17, 2, 0),
        step("swim", "🏊", 4, 0, 3, weekdays=[3]),
        step("teeth", "🪥", 6, 1, 4),
        step("znueni", "🍎", 5, 0, 3, questions=ask("snackbox", "🍱", 2)),
        step("shoes", "👟", 5, 1, 3, questions=ask("bag", "🎒", 2)),
        step("door", "🚪", 2, 0, 0),
    ]


class Routine(_Model):
    week: dict[Weekday, DaySchedule] = Field(default_factory=default_week)
    steps: Annotated[list[Step], Field(max_length=40)] = Field(default_factory=default_steps)
    one_offs: Annotated[list[OneOff], Field(max_length=400)] = []
    municipality: Text = ""
    holidays_enabled: bool = True
    public_holidays_enabled: bool = True
    school_holidays: Annotated[list[DateRange], Field(max_length=200)] = []
    wake_scene_minutes: Annotated[int, Field(ge=0, le=60)] = 10
    voice_languages: Annotated[list[Literal["en", "de", "gsw", "el"]], Field(max_length=4)] = ["de"]
    mix_languages: bool = True
    check_back_repeat_minutes: Annotated[int, Field(ge=1, le=60)] = 2
    questions: Annotated[list[Question], Field(max_length=40)] = []
    extras: Annotated[list[Extra], Field(max_length=10)] = []
    reminder_spacing: Literal["log", "even"] = "log"
    clock_style: Literal["slices", "timer"] = "slices"
    check_back_max_repeats: Annotated[int, Field(ge=0, le=10)] = 3
    star_goal: Annotated[int, Field(ge=1, le=30)] = 5
    treat_icon: Icon = "🎁"
    late_max_minutes: Annotated[int, Field(ge=1, le=60)] = 20

    @model_validator(mode="after")
    def _ids(self) -> Self:
        if len({s.id for s in self.steps}) != len(self.steps):
            raise ValueError("step ids must be different")
        return self


@dataclass(frozen=True)
class PlannedStep:
    step: Step
    color: str
    start: int
    end: int


@dataclass(frozen=True)
class PlannedQuestion:
    question: Question
    at: int
    name: str  # as the tablet's questionKey()


@dataclass(frozen=True)
class DayPlan:
    day: date
    wake: int
    leave: int
    steps: list[PlannedStep]
    # Every question of the morning in the order they are asked, those inside steps too.
    questions: list[PlannedQuestion] = field(default_factory=list)
    kind: Literal["morning", "routine", "checklist"] = "morning"
    remind_every: int = 0  # minutes, for a checklist


OffReason = Literal["", "weekday", "skipped", "school", "public"]


def off_reason(day: date, r: Routine) -> OffReason:
    kinds = {o.kind for o in r.one_offs if o.date == day}
    if "skip" in kinds:
        return "skipped"
    if "on" in kinds:
        return ""
    schedule = r.week.get(day.isoweekday())
    if schedule is None or not schedule.enabled:
        return "weekday"
    if r.public_holidays_enabled and public_holiday(day):
        return "public"
    if r.holidays_enabled and school_holiday(day, r):
        return "school"
    return ""


def school_holiday(day: date, r: Routine) -> DateRange | None:
    return next((h for h in r.school_holidays if h.enabled and h.from_ <= day <= h.to), None)


def plan(day: date, r: Routine, ignore_off: bool = False) -> DayPlan | None:
    """The routine of a day, None on a day off. With ignore_off also for holidays and skipped
    days (to show what is left out), but not for a weekday that is switched off."""
    reason = off_reason(day, r)
    if reason and not (ignore_off and reason != "weekday"):
        return None
    weekday = day.isoweekday()
    base = r.week.get(weekday) or DaySchedule()
    on = next((o for o in r.one_offs if o.date == day and o.kind == "on"), None)
    once = next((o for o in r.one_offs if o.date == day and o.kind == "leave"), None)

    def first(*values: int | None) -> int:
        return next(v for v in values if v is not None)

    wake = first(on.wake if on else None, once.wake if once else None, base.wake)
    leave = first(once.leave if once else None, on.leave if on else None, base.leave)
    if leave <= wake:
        leave = wake + 30
    active = [
        (s, s.color or _color_at(i))
        for i, s in enumerate(r.steps)
        if s.enabled and (not s.weekdays or weekday in s.weekdays)
    ]
    steps = _slices(active, wake, leave)
    questions = [
        PlannedQuestion(q, max(wake, leave - q.minutes_before), f"q:routine:{q.id}")
        for q in r.questions
        if q.enabled and (not q.weekdays or weekday in q.weekdays)
    ]
    for s in steps:
        if s.end > s.start:
            for q in s.step.questions:
                if q.enabled:
                    # Inside its step, so that it comes before the next one starts.
                    at = min(s.start + q.at_minute, max(s.start, s.end - 1))
                    questions.append(PlannedQuestion(q, at, f"q:{s.step.id}:{q.id}"))
    questions.sort(key=lambda q: q.at)
    return DayPlan(day, wake, leave, steps, questions)


def day_plans(day: date, r: Routine) -> list[DayPlan]:
    """Everything the watch does on a day, in time order. What would overlap the morning (which can
    be moved for one day) or something earlier is left out."""
    morning = plan(day, r)
    plans = [morning] if morning and morning.steps else []
    kinds = {o.kind for o in r.one_offs if o.date == day}
    free = "skip" in kinds or (
        "on" not in kinds
        and bool(
            (r.public_holidays_enabled and public_holiday(day))
            or (r.holidays_enabled and school_holiday(day, r))
        )
    )
    for x in sorted(r.extras, key=lambda x: x.span()):
        start, end = x.span()
        if not x.runs_on(day.isoweekday()) or (free and not x.on_days_off):
            continue
        if any(start < p.leave and p.wake < end for p in plans):
            continue
        colored = [(s, s.color or _color_at(i)) for i, s in enumerate(x.steps) if s.enabled]
        steps = _slices(colored, start, end)
        plans.append(DayPlan(day, start, end, steps, [], x.kind, x.remind_every))
    return sorted(plans, key=lambda p: p.wake)


def overlap(r: Routine) -> bool:
    """Whether two routines of an ordinary week are at the same time."""
    for d in range(1, 8):
        spans = [x.span() for x in r.extras if x.runs_on(d)]
        if (w := r.week.get(d)) and w.enabled and r.steps:
            spans.append((w.wake, max(w.leave, w.wake + 1)))
        spans.sort()
        if any(a[1] > b[0] for a, b in pairwise(spans)):
            return True
    return False


def _color_at(i: int) -> str:
    return SLICE_COLORS[i % len(SLICE_COLORS)]


def _slices(active: list[tuple[Step, str]], wake: int, leave: int) -> list[PlannedStep]:
    """Back to back in list order, the last one ending at leave time. What would begin before
    wake time is cut off there (and may become empty)."""
    out: list[PlannedStep] = []
    end = leave
    for step, color in reversed(active):
        start = end - max(1, step.minutes)
        out.append(PlannedStep(step, color, max(start, wake), max(end, wake)))
        end = start
    out.reverse()
    return out


def starts_too_early(r: Routine) -> bool:
    """The steps of a timed routine would have to begin on the day before."""
    return any(x.enabled and x.kind == "routine" and x.length() > x.end for x in r.extras)


def too_full(r: Routine) -> OffReason | Literal["steps", "questions"]:
    """Whether some weekday has more steps or questions than the watch can take."""
    for d in range(1, 8):
        steps = [s for s in r.steps if s.enabled and (not s.weekdays or d in s.weekdays)]
        extra = [q for q in r.questions if q.enabled and (not q.weekdays or d in q.weekdays)]
        if len(steps) > MAX_STEPS_A_DAY:
            return "steps"
        if len(extra) + sum(q.enabled for s in steps for q in s.questions) > MAX_QUESTIONS_A_DAY:
            return "questions"
    return ""


# ---- Public holidays (Kanton Zürich) ---------------------------------------------------------


def public_holiday(day: date) -> str:
    easter = easter_sunday(day.year)
    fixed = {
        (1, 1): "Neujahr",
        (1, 2): "Berchtoldstag",
        (5, 1): "Tag der Arbeit",
        (8, 1): "Bundesfeiertag",
        (12, 25): "Weihnachten",
        (12, 26): "Stephanstag",
    }
    moving = {-2: "Karfreitag", 1: "Ostermontag", 39: "Auffahrt", 50: "Pfingstmontag"}
    return fixed.get((day.month, day.day)) or moving.get((day - easter) // timedelta(days=1), "")


def easter_sunday(year: int) -> date:
    """Anonymous Gregorian algorithm (Meeus/Jones/Butcher)."""
    a = year % 19
    b, c = divmod(year, 100)
    d, e = divmod(b, 4)
    g = (b - (b + 8) // 25 + 1) // 3
    h = (19 * a + b - d - g + 15) % 30
    i, k = divmod(c, 4)
    n = (32 + 2 * e + 2 * i - h - k) % 7
    m = (a + 11 * h + 22 * n) // 451
    month, day = divmod(h + n - 7 * m + 114, 31)
    return date(year, month, day + 1)
