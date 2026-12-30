import re
from datetime import date, timedelta
from pathlib import Path

import pytest

from morningserver.routine import (
    DateRange,
    DaySchedule,
    Extra,
    OneOff,
    Question,
    Routine,
    Step,
    day_plans,
    easter_sunday,
    off_reason,
    plan,
    public_holiday,
    starts_too_early,
    too_full,
)

MONDAY = date(2027, 1, 11)


def test_a_normal_morning_ends_at_leave_time() -> None:
    p = plan(MONDAY, Routine())
    assert p is not None
    assert (p.wake, p.leave) == (420, 470)
    assert [(s.step.id, s.start, s.end) for s in p.steps] == [
        ("dressed", 425, 435),
        ("breakfast", 435, 452),
        ("teeth", 452, 458),
        ("znueni", 458, 463),
        ("shoes", 463, 468),
        ("door", 468, 470),
    ]
    assert [(q.question.id, q.at) for q in p.questions] == [
        ("underwear", 428),
        ("snackbox", 460),
        ("bag", 465),
    ]
    # Colours follow the place in the list, so they don't change on days without swimming.
    assert p.steps[2].color == "FF8BD16A"


def test_extras_only_on_their_weekday_and_cut_at_wake_time() -> None:
    p = plan(date(2027, 1, 13), Routine())
    assert p is not None
    assert "swim" in [s.step.id for s in p.steps]
    assert p.leave == 465
    early = Routine(week={1: DaySchedule(wake=450, leave=470)})
    cut = plan(MONDAY, early)
    assert cut is not None
    assert [(s.start, s.end) for s in cut.steps][:3] == [(450, 450), (450, 452), (452, 458)]
    # A question in a step that is cut away is not asked.
    assert "underwear" not in [q.question.id for q in cut.questions]


def test_what_wins_on_a_day() -> None:
    day = date(2027, 1, 1)  # Friday, New Year, in the school holidays
    r = Routine(school_holidays=[DateRange(from_=date(2026, 12, 21), to=day)])
    assert off_reason(day, r) == "public"
    assert off_reason(day, r.model_copy(update={"public_holidays_enabled": False})) == "school"
    on = OneOff(date=day, kind="on", wake=480, leave=540)
    assert off_reason(day, r.model_copy(update={"one_offs": [on]})) == ""
    skip = OneOff(date=day, kind="skip")
    assert off_reason(day, r.model_copy(update={"one_offs": [on, skip]})) == "skipped"
    assert off_reason(day + timedelta(days=1), r) == "weekday"


def test_one_time_changes() -> None:
    saturday = MONDAY - timedelta(days=2)
    r = Routine(
        one_offs=[
            OneOff(date=MONDAY, kind="leave", leave=500),
            OneOff(date=saturday, kind="on", wake=540, leave=600),
        ]
    )
    monday = plan(MONDAY, r)
    assert monday is not None and (monday.wake, monday.leave) == (420, 500)
    extra = plan(saturday, r)
    assert extra is not None and (extra.wake, extra.leave) == (540, 600)
    assert plan(saturday - timedelta(days=7), r, ignore_off=True) is None


def test_question_of_the_whole_routine() -> None:
    q = [Question(id="a", icon="🎒", minutes_before=600), Question(id="b", icon="🎒", weekdays=[2])]
    p = plan(MONDAY, Routine(steps=[Step(id="door", icon="🚪", minutes=2)], questions=q))
    assert p is not None and [(x.question.id, x.at) for x in p.questions] == [("a", 420)]


def test_holidays_of_the_canton() -> None:
    assert easter_sunday(2027) == date(2027, 3, 28)
    assert public_holiday(date(2027, 3, 26)) == "Karfreitag"
    assert public_holiday(date(2027, 5, 6)) == "Auffahrt"
    assert public_holiday(date(2027, 5, 17)) == "Pfingstmontag"
    assert public_holiday(MONDAY) == ""


@pytest.mark.parametrize(("extra", "full"), [(5, ""), (6, "steps")])
def test_too_full_for_the_watch(extra: int, full: str) -> None:
    more = [Step(id=f"x{i}", icon="📚", minutes=1) for i in range(extra)]
    r = Routine()
    assert too_full(r.model_copy(update={"steps": more + r.steps})) == full


def test_tablet_and_server_share_the_same_settings() -> None:
    app = Path(__file__).parents[2] / "app/src/main/java/app/morningroutine/data/ServerRoutine.kt"
    fields = re.search(r"val SERVER_FIELDS = setOf\((.*?)\)", app.read_text("utf-8"), re.DOTALL)
    assert fields is not None
    assert set(re.findall(r'"(\w+)"', fields[1])) == set(Routine().model_dump(by_alias=True)) - {
        "extras"  # only the watch has them
    }


def test_a_routine_begins_after_midnight() -> None:
    steps = [Step(id="tidy", icon="🧹", minutes=50), Step(id="sleep", icon="🌙", minutes=10)]
    x = Extra(id="e", end=60, steps=steps)

    def early(**change: object) -> bool:
        return starts_too_early(Routine(extras=[x.model_copy(update=change)]))

    assert not early()
    assert early(end=59)
    assert not early(end=59, enabled=False)
    assert not early(end=59, kind="checklist", start=0)


def test_reads_the_tablets_own_json() -> None:
    r = Routine.model_validate(
        {
            "setupDone": True,
            "pin": "0000",
            "week": {"1": {"enabled": True, "wake": 400, "leave": 460}},
            "steps": [{"id": "door", "icon": "🚪", "minutesBefore": 5, "minutes": 0}],
            "schoolHolidays": [{"from": "2027-02-08", "to": "2027-02-19", "name": "Sport"}],
            "voiceLanguages": ["gsw", "en"],
        }
    )
    out = r.model_dump(mode="json", by_alias=True)
    assert "pin" not in out
    assert out["week"] == {"1": {"enabled": True, "wake": 400, "leave": 460}}
    assert out["schoolHolidays"][0]["from"] == "2027-02-08"


def test_other_routines_and_checklists() -> None:
    steps = [Step(id="tidy", icon="🧹", minutes=10), Step(id="sleep", icon="🌙", minutes=5)]
    evening = Extra(id="e", end=1170, on_days_off=True, steps=steps)
    bag = Extra(id="b", kind="checklist", start=960, end=1080, weekdays=[1, 7], steps=steps)
    r = Routine(extras=[evening, bag])

    def kinds(day: date, r: Routine) -> list[tuple[str, int, int]]:
        return [(p.kind, p.wake, p.leave) for p in day_plans(day, r)]

    late = ("routine", 1155, 1170)
    assert kinds(MONDAY, r) == [("morning", 420, 470), ("checklist", 960, 1080), late]
    assert kinds(MONDAY + timedelta(days=1), r) == [("morning", 420, 470), late]
    # A Sunday has no morning, but can have the others, unless it is in the holidays
    sunday = MONDAY + timedelta(days=6)
    assert kinds(sunday, r) == [("checklist", 960, 1080), late]
    holidays = [DateRange.model_validate({"from": sunday, "to": sunday})]
    assert kinds(sunday, r.model_copy(update={"school_holidays": holidays})) == [late]
    skipped = [OneOff(date=MONDAY, kind="skip")]
    assert kinds(MONDAY, r.model_copy(update={"one_offs": skipped})) == [late]
    # The morning was moved over the checklist for one day
    moved = [OneOff(date=MONDAY, kind="leave", leave=1000)]
    assert kinds(MONDAY, r.model_copy(update={"one_offs": moved})) == [
        ("morning", 420, 1000),
        late,
    ]
    off = [evening.model_copy(update={"enabled": False}), Extra(id="empty")]
    assert kinds(MONDAY, r.model_copy(update={"extras": off})) == [("morning", 420, 470)]
