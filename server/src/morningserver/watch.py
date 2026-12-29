"""The bytes the watch understands: plans to it, results from it.

The format is defined in protocol/PROTOCOL.md of the watch's repository (docdru/focuspinetime),
version 3. watch_icons.json and tests/vectors/ are copies of its files.
"""

import json
import struct
import zlib
from dataclasses import dataclass
from datetime import date, timedelta
from pathlib import Path

from morningserver.routine import (
    MAX_QUESTIONS_A_DAY,
    MAX_STEPS_A_DAY,
    SLICE_COLORS,
    DayPlan,
    PlannedQuestion,
    PlannedStep,
    Routine,
    day_plans,
)

EPOCH = date(1970, 1, 1)
MAX_BYTES = 2560
MAX_ENTRIES = 56
DAYS = 14
HEADER = struct.Struct("<2sBBI8B")
ENTRY = struct.Struct("<HHHBBBB")
KINDS = ("morning", "routine", "checklist")
RESULT = struct.Struct("<HHBBHH")
OTHER, GIFT = "🙋", "🎁"


def _plain(emoji: str) -> str:
    return emoji.replace("\ufe0f", "")


ICONS: dict[str, int] = {
    _plain(i["emoji"]): i["id"]
    for i in json.loads((Path(__file__).parent / "watch_icons.json").read_text("utf-8"))["icons"]
    if not i.get("ui")
}
ICONS["📖"] = ICONS["📚"]  # the tablet has two pictures for books


def icon_id(emoji: str, fallback: str = OTHER) -> int:
    """The watch's picture for an emoji; one it doesn't have becomes "something else"."""
    return ICONS.get(_plain(emoji), ICONS[_plain(fallback)])


def _color(argb: str) -> int:
    return SLICE_COLORS.index(argb.upper()) if argb.upper() in SLICE_COLORS else _nearest(argb)


def _nearest(argb: str) -> int:
    def rgb(c: str) -> tuple[int, int, int]:
        return int(c[2:4], 16), int(c[4:6], 16), int(c[6:8], 16)

    own = rgb(argb)
    return min(
        range(len(SLICE_COLORS)),
        key=lambda i: sum((a - b) ** 2 for a, b in zip(own, rgb(SLICE_COLORS[i]), strict=True)),
    )


def steps_of(p: DayPlan) -> list[PlannedStep]:
    return p.steps[-MAX_STEPS_A_DAY:]


def questions_of(p: DayPlan) -> list[PlannedQuestion]:
    return p.questions[:MAX_QUESTIONS_A_DAY]


def _entry(p: DayPlan) -> bytes:
    steps, questions = steps_of(p), questions_of(p)
    head = ENTRY.pack(
        (p.day - EPOCH).days,
        p.wake,
        p.leave,
        len(steps),
        len(questions),
        KINDS.index(p.kind),
        p.remind_every if p.kind == "checklist" else 0,
    )
    return (
        head
        + b"".join(
            bytes(
                [
                    icon_id(s.step.icon),
                    _color(s.color),
                    max(1, s.step.minutes),
                    min(s.step.reminders, 6),
                    s.step.check_back_after,
                ]
            )
            for s in steps
        )
        + b"".join(struct.pack("<BH", icon_id(q.question.icon), q.at) for q in questions)
    )


def encode(r: Routine, days: list[DayPlan]) -> tuple[int, bytes]:
    """(plan id, plan). The id is made from the content, so the same plan has the same id."""
    entries: list[bytes] = []
    size = HEADER.size + 4
    for p in days:
        if not p.steps or p.leave > 1439 or len(entries) == MAX_ENTRIES:
            continue
        entry = _entry(p)
        if size + len(entry) > MAX_BYTES:
            break  # the watch gets the later days with a later sync
        entries.append(entry)
        size += len(entry)

    def build(plan_id: int) -> bytes:
        body = HEADER.pack(
            b"FP",
            3,
            len(entries),
            plan_id,
            int(r.reminder_spacing == "even"),
            r.wake_scene_minutes,
            r.check_back_repeat_minutes,
            r.check_back_max_repeats,
            r.late_max_minutes,
            r.star_goal,
            icon_id(r.treat_icon, GIFT),
            0,
        ) + b"".join(entries)
        return body + struct.pack("<I", zlib.crc32(body))

    plan_id = zlib.crc32(build(0)[:-4])
    return plan_id, build(plan_id)


def plan_for(r: Routine, today: date) -> tuple[int, bytes]:
    return encode(r, [p for n in range(DAYS) for p in day_plans(today + timedelta(days=n), r)])


@dataclass(frozen=True)
class Result:
    day: date
    start: int  # minutes after midnight
    morning: bool
    star: bool
    finished: bool
    finished_at: int | None


def decode_results(data: bytes) -> list[Result]:
    if len(data) % RESULT.size:
        raise ValueError("results are cut off")
    out = []
    for day, wake, _steps, flags, _done, at in RESULT.iter_unpack(data):
        out.append(
            Result(
                EPOCH + timedelta(days=day),
                wake,
                not flags & 4,
                bool(flags & 1),
                bool(flags & 2),
                at if at < 1440 else None,
            )
        )
    return out
