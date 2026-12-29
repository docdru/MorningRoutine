import json
import struct
import zlib
from datetime import date, timedelta
from pathlib import Path

import pytest

from morningserver.routine import SLICE_COLORS, DaySchedule, Extra, OneOff, Question, Routine, Step
from morningserver.watch import (
    HEADER,
    ICONS,
    MAX_BYTES,
    RESULT,
    decode_results,
    icon_id,
    plan_for,
)

VECTORS = Path(__file__).parent / "vectors"
KEYS = {
    i["key"]: i["emoji"]
    for i in json.loads(
        (Path(__file__).parents[1] / "src/morningserver/watch_icons.json").read_text("utf-8")
    )["icons"]
}


def _minutes(t: str) -> int:
    return int(t[:2]) * 60 + int(t[3:])


def _with_id(data: bytes, plan_id: int) -> bytes:
    body = data[:4] + struct.pack("<I", plan_id) + data[8:-4]
    return body + struct.pack("<I", zlib.crc32(body))


def test_same_bytes_as_the_watchs_test_data() -> None:
    """The first two mornings of the vector the firmware is tested with."""
    v = json.loads((VECTORS / "school-morning.json").read_text())
    wanted = (VECTORS / "school-morning.bin").read_bytes()
    o = v["options"]
    first, second = v["entries"][:2]

    def steps(entry: dict[str, list[dict[str, int | str]]], day: int) -> list[Step]:
        colors = SLICE_COLORS
        return [
            Step(
                id=f"{day}{s['icon']}",
                icon=KEYS[str(s["icon"])],
                color=colors[int(s["color"])],
                minutes=int(s["minutes"]),
                reminders=int(s.get("reminders", 0)),
                check_back_after=int(s.get("askAfter", 0)),
                weekdays=[day],
            )
            for s in entry["steps"]
        ]

    r = Routine(
        week={
            d: DaySchedule(wake=_minutes(e["wake"]), leave=_minutes(e["leave"]))
            for d, e in ((1, first), (3, second))
        },
        steps=steps(first, 1) + steps(second, 3),
        questions=[
            Question(
                id=q["icon"],
                icon=KEYS[q["icon"]],
                minutes_before=_minutes(first["leave"]) - _minutes(q["at"]),
                weekdays=[1],
            )
            for q in first["questions"]
        ],
        wake_scene_minutes=o["sceneMinutes"],
        check_back_repeat_minutes=o["repeatMinutes"],
        check_back_max_repeats=o["maxRepeats"],
        late_max_minutes=o["lateMinutes"],
        star_goal=o["starGoal"],
        # only this week
        one_offs=[OneOff(date=date(2027, 1, d), kind="skip") for d in range(14, 28)],
    )
    _, data = plan_for(r, date(2027, 1, 10))
    data = _with_id(data, v["planId"])
    # The vector has a third entry, an evening routine: the same up to there, except the count.
    end = 16 + 10 + 6 * 5 + 3 * 3 + 10 + 4 * 5
    assert data[3] == 2
    assert data[4:end] == wanted[4:end]
    assert len(data) == end + 4


def test_afternoon_and_evening() -> None:
    """The bytes of the firmware's test data: a morning, a checklist and an evening."""
    v = json.loads((VECTORS / "afternoon.json").read_text())
    wanted = (VECTORS / "afternoon.bin").read_bytes()

    def steps(entry: dict[str, list[dict[str, int | str]]]) -> list[Step]:
        return [
            Step(
                id=str(s["icon"]),
                icon=KEYS[str(s["icon"])],
                color=SLICE_COLORS[int(s["color"])],
                minutes=int(s["minutes"]),
                reminders=int(s.get("reminders", 0)),
                check_back_after=int(s.get("askAfter", 0)),
            )
            for s in entry["steps"]
        ]

    morning, bag, evening = v["entries"]
    r = Routine(
        week={1: DaySchedule(wake=_minutes(morning["wake"]), leave=_minutes(morning["leave"]))},
        steps=steps(morning),
        extras=[
            Extra(id="evening", end=_minutes(evening["leave"]), weekdays=[1], steps=steps(evening)),
            Extra(
                id="bag",
                kind="checklist",
                start=_minutes(bag["wake"]),
                end=_minutes(bag["leave"]),
                remind_every=bag["remindEvery"],
                weekdays=[1],
                steps=steps(bag),
            ),
        ],
        one_offs=[OneOff(date=date(2027, 1, 18), kind="skip")],
    )
    _, data = plan_for(r, date(2027, 1, 10))
    assert _with_id(data, v["planId"]) == wanted


def test_empty_plan_and_stable_id() -> None:
    off = Routine(week={d: DaySchedule(enabled=False) for d in range(1, 8)})
    plan_id, data = plan_for(off, date(2027, 1, 10))
    assert len(data) == 20 and data[3] == 0
    assert HEADER.unpack_from(data)[3] == plan_id
    assert plan_for(off, date(2027, 1, 11))[0] == plan_id
    assert plan_for(Routine(), date(2027, 1, 10))[0] != plan_id


def test_a_big_plan_fits_the_watch() -> None:
    steps = [Step(id=f"{i}", icon="📚", minutes=4, reminders=9) for i in range(12)]
    questions = [Question(id=f"{i}", icon="🎒", minutes_before=i) for i in range(8)]
    week = {d: DaySchedule() for d in range(1, 8)}
    _, data = plan_for(Routine(steps=steps, questions=questions, week=week), date(2027, 1, 10))
    assert len(data) <= MAX_BYTES
    assert data[3] == 14
    assert zlib.crc32(data[:-4]) == struct.unpack("<I", data[-4:])[0]
    assert data[16 + 10 + 3] == 6  # reminders the watch can do


def test_icons() -> None:
    assert icon_id("🛏️") == icon_id("🛏") == ICONS["🛏"]
    assert icon_id("🦖") == ICONS["🙋"]
    assert icon_id("🦖", "🎁") == ICONS["🎁"]
    assert "⭐" not in ICONS  # the watch's own pictures


def test_results() -> None:
    day = (date(2027, 1, 11) - date(1970, 1, 1)).days
    data = RESULT.pack(day, 420, 6, 3, 63, 468) + RESULT.pack(day + 1, 420, 6, 0, 1, 0xFFFF)
    a, b = decode_results(data)
    assert (a.day, a.star, a.finished, a.finished_at) == (date(2027, 1, 11), True, True, 468)
    assert a.morning and a.start == 420
    assert (b.day - a.day, b.star, b.finished, b.finished_at) == (
        timedelta(days=1),
        False,
        False,
        None,
    )
    (evening,) = decode_results(RESULT.pack(day, 1150, 3, 7, 7, 1160))
    assert (evening.morning, evening.start, evening.star) == (False, 1150, True)
    with pytest.raises(ValueError, match="cut off"):
        decode_results(data[:-1])
