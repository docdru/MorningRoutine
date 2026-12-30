"""What was tapped this morning, on the watch or the tablet, so that nobody has to tap twice.

A step only ever goes from open to done, so the taps of both devices simply add up. Only one
device asks "is it done?": the watch, as long as it is connected and the child answers it.

The names of steps and questions are those of the tablet's RoutineEngine: a step's id, and
"q:<step id or routine>:<question id>".
"""

from dataclasses import dataclass
from datetime import date, timedelta

from sqlalchemy import Connection, insert, select, update

from morningserver import stars, watch
from morningserver.clock import Clock, to_db
from morningserver.db import begin_immediate, taps
from morningserver.routine import MAX_STEPS_A_DAY, DayPlan

# The bridge reports after each tap and at least every 50 seconds while the watch is connected.
CONNECTED = timedelta(seconds=75)
# A question that nobody answers: the watch may lie somewhere. The tablet asks too, then.
UNANSWERED = timedelta(seconds=90)
MAX_NAMES = 100


@dataclass(frozen=True)
class Taps:
    done: list[str]
    watch_asks: bool


def read(conn: Connection, child_id: int, today: date, clock: Clock) -> Taps:
    row = conn.execute(select(taps).where(taps.c.child_id == child_id)).first()
    if row is None or row.day != today.isoformat():
        return Taps([], False)
    now = to_db(clock.now())
    connected = row.watch_at is not None and now - row.watch_at < CONNECTED
    ignored = row.asking_since is not None and now - row.asking_since > UNANSWERED
    return Taps(row.done, connected and not ignored)


def token(conn: Connection, child_id: int, today: date, clock: Clock) -> str:
    """Changes with everything read() and finished() say."""
    t = read(conn, child_id, today, clock)
    over = stars.finished(conn, child_id, today)
    return f"{today}.{len(t.done)}.{int(t.watch_asks)}.{int(over)}"


def _add(
    conn: Connection, child_id: int, today: date, done: list[str], **values: object
) -> list[str]:
    begin_immediate(conn)
    row = conn.execute(select(taps).where(taps.c.child_id == child_id)).first()
    if row is None:
        conn.execute(insert(taps).values(child_id=child_id, day="", done=[]))
    if row is None or row.day != today.isoformat():
        old: list[str] = []
        values = {"watch_at": None, "asking": "", "asking_since": None} | values
    else:
        old = row.done
    new = (old + [n for n in dict.fromkeys(done) if n not in old])[:MAX_NAMES]
    conn.execute(
        update(taps)
        .where(taps.c.child_id == child_id)
        .values(day=today.isoformat(), done=new, **values)
    )
    return new


def from_tablet(conn: Connection, child_id: int, today: date, done: list[str]) -> None:
    _add(conn, child_id, today, done)


def names(plan: DayPlan) -> dict[int, str]:
    """Bit in the watch's mask to name, in the order watch.py puts them into the plan."""
    steps = {i: s.step.id for i, s in enumerate(watch.steps_of(plan))}
    return steps | {MAX_STEPS_A_DAY + i: q.name for i, q in enumerate(watch.questions_of(plan))}


def from_watch(
    conn: Connection,
    child_id: int,
    plan: DayPlan,
    mask: int,
    asking: int | None,
    asks: bool,
    clock: Clock,
) -> int:
    """The watch runs today's routine. Returns everything that is done, as a mask."""
    bits = names(plan)
    row = conn.execute(select(taps).where(taps.c.child_id == child_id)).first()
    now = to_db(clock.now())
    question = "" if asking is None else bits.get(asking, "")
    same = row is not None and row.day == plan.day.isoformat() and row.asking == question
    done = _add(
        conn,
        child_id,
        plan.day,
        [name for bit, name in bits.items() if mask >> bit & 1],
        watch_at=now if asks else None,
        asking=question,
        asking_since=(row.asking_since if same and row else now) if question else None,
    )
    out = mask
    for bit, name in bits.items():
        out |= (name in done) << bit
    if stars.finished(conn, child_id, plan.day):
        out |= 1 << (len(watch.steps_of(plan)) - 1)  # the last step is the way out of the door
    return out


def watch_gone(conn: Connection, child_id: int, today: date) -> None:
    _add(conn, child_id, today, [], watch_at=None, asking="", asking_since=None)
