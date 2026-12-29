"""One star count per child, no matter where the morning was done.

A morning on the watch and the tablet is one row, so it can give one star at most. As in the
tablet app, a finished morning without a star ends the streak; a morning nobody finished (a
sick day) neither counts nor ends it.

The other routines and the checklists, which only the watch has, earn a star each. They don't
touch the streak.
"""

from dataclasses import dataclass
from datetime import date, timedelta
from typing import Any, Literal

from sqlalchemy import Connection, Row, func, insert, select, update

from morningserver.clock import Clock, to_db
from morningserver.db import begin_immediate, children, extra_stars, mornings, star_changes

Source = Literal["watch", "tablet"]
OLDEST = timedelta(days=60)  # what a device may still report


@dataclass(frozen=True)
class Stars:
    stars: int
    streak: int
    best: int


def record(
    conn: Connection,
    child_id: int,
    today: date,
    source: Source,
    day: date,
    star: bool,
    finished: bool,
    finished_at: int | None,
) -> None:
    """Add a device's report of a morning. Reports repeat, so this can run again and again."""
    if not (today - OLDEST <= day <= today) or not (finished or star):
        return  # a device with a wrong clock, or a morning that still runs
    begin_immediate(conn)
    where = (mornings.c.child_id == child_id) & (mornings.c.day == day.isoformat())
    old = conn.execute(select(mornings).where(where)).first()
    values = {"star": star, "finished": True, "finished_at": finished_at, "source": source}
    if old is None:
        conn.execute(insert(mornings).values(child_id=child_id, day=day.isoformat(), **values))
    elif star and not old.star:
        conn.execute(update(mornings).where(where).values(**values))


def record_extra(
    conn: Connection,
    child_id: int,
    today: date,
    day: date,
    start: int,
    name: str,
    finished_at: int | None,
) -> None:
    """A star for another routine or a checklist. Reports repeat here too."""
    if not (today - OLDEST <= day <= today):
        return
    begin_immediate(conn)
    values = {"child_id": child_id, "day": day.isoformat(), "start": start}
    where = [extra_stars.c[k] == v for k, v in values.items()]
    if conn.execute(select(extra_stars.c.id).where(*where)).first() is None:
        conn.execute(insert(extra_stars).values(name=name, finished_at=finished_at, **values))


def finished(conn: Connection, child_id: int, day: date) -> bool:
    """The child is out of the door, on whichever device. The other one can stop asking."""
    where = (mornings.c.child_id == child_id) & (mornings.c.day == day.isoformat())
    return bool(conn.execute(select(mornings.c.finished).where(where)).scalar())


def change(conn: Connection, child_id: int, stars: int, reason: str, clock: Clock) -> None:
    conn.execute(
        insert(star_changes).values(
            child_id=child_id, stars=stars, reason=reason, created_at=to_db(clock.now())
        )
    )


def count(conn: Connection, child: Row[Any]) -> Stars:
    given = conn.execute(
        select(func.coalesce(func.sum(star_changes.c.stars), 0)).where(
            star_changes.c.child_id == child.id
        )
    ).scalar_one()
    earned = conn.execute(
        select(func.count()).select_from(extra_stars).where(extra_stars.c.child_id == child.id)
    ).scalar_one()
    streak, best = 0, child.best_streak
    for day, star in conn.execute(
        select(mornings.c.day, mornings.c.star)
        .where(mornings.c.child_id == child.id)
        .order_by(mornings.c.day)
    ):
        earned += star
        if day >= child.streak_from:
            streak = streak + 1 if star else 0
            best = max(best, streak)
    return Stars(max(0, earned + given), streak, best)


def give(conn: Connection, child: Row[Any], stars: int, clock: Clock) -> None:
    """A parent adds or takes stars; the count never goes below 0."""
    begin_immediate(conn)
    now = count(conn, child).stars
    change(conn, child.id, max(stars, -now), "parent", clock)


def reset(conn: Connection, child: Row[Any], today: date, clock: Clock) -> None:
    """Back to no stars and no streak. The best streak stays."""
    begin_immediate(conn)
    now = count(conn, child)
    change(conn, child.id, -now.stars, "reset", clock)
    conn.execute(
        update(children)
        .where(children.c.id == child.id)
        .values(streak_from=(today + timedelta(days=1)).isoformat(), best_streak=now.best)
    )
