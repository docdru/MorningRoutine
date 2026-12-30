"""Admin: children with their routine, days, stars and devices."""

import logging
from datetime import date, datetime, timedelta
from typing import Annotated, Any

from fastapi import APIRouter, Depends, Request
from pydantic import BaseModel, Field, StringConstraints
from sqlalchemy import Connection, Row, delete, insert, select, update
from starlette.concurrency import run_in_threadpool

from morningserver import holidays, stars, watch
from morningserver.clock import Clock, from_db, to_db
from morningserver.db import (
    begin_immediate,
    children,
    devices,
    extra_stars,
    insert_id,
    mornings,
    pairing_codes,
)
from morningserver.deps import (
    get_clock,
    get_conn,
    get_today,
    require_admin,
    require_admin_csrf,
)
from morningserver.errors import ApiError
from morningserver.routine import (
    DateRange,
    OffReason,
    Routine,
    off_reason,
    overlap,
    plan,
    public_holiday,
    school_holiday,
    starts_too_early,
    too_full,
)
from morningserver.security import new_pairing_code

log = logging.getLogger("morningserver")

router = APIRouter(prefix="/api/admin/children", tags=["admin: children"])
PAIRING_TTL = timedelta(minutes=10)
PREVIEW_DAYS = 14
MAX_CHILDREN = 20

Conn = Annotated[Connection, Depends(get_conn, scope="function")]
Now = Annotated[Clock, Depends(get_clock)]
Today = Annotated[date, Depends(get_today)]
Name = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=40)]


class ChildRef(BaseModel):
    id: int
    name: str


class NameIn(BaseModel):
    name: Name


class StepOut(BaseModel):
    id: str
    color: str
    start: int
    end: int


class QuestionOut(BaseModel):
    icon: str
    at: int


class DayOut(BaseModel):
    """A coming day. On holidays and skipped days the routine that is left out is there too."""

    date: date
    off: OffReason
    off_name: str
    wake: int | None
    leave: int | None
    steps: list[StepOut]
    questions: list[QuestionOut]


class ExtraStarOut(BaseModel):
    date: str
    name: str
    start: int
    finished_at: int | None


class MorningOut(BaseModel):
    date: str
    star: bool
    finished_at: int | None
    source: str


class DeviceOut(BaseModel):
    id: int
    name: str
    app_version: str
    paired_at: datetime
    last_seen_at: datetime | None


class ChildOut(BaseModel):
    id: int
    name: str
    version: int
    routine: Routine
    days: list[DayOut]
    stars: int
    streak: int
    best: int
    mornings: list[MorningOut]
    extra_stars: list[ExtraStarOut]
    devices: list[DeviceOut]
    watch_seen_at: datetime | None
    watch_current: bool  # the watch has the newest plan


class RoutineIn(BaseModel):
    version: int
    routine: Routine


class StarsIn(BaseModel):
    stars: Annotated[int, Field(ge=-100, le=100)]


class PairingOut(BaseModel):
    code: str
    expires_at: datetime


class HolidaysOut(BaseModel):
    found: int
    child: ChildOut


def load(conn: Connection, child_id: int) -> Row[Any]:
    row = conn.execute(select(children).where(children.c.id == child_id)).first()
    if row is None:
        raise ApiError(404, "child_not_found")
    return row


def _day(day: date, r: Routine) -> DayOut:
    off = off_reason(day, r)
    p = plan(day, r, ignore_off=True)
    holiday = school_holiday(day, r)
    return DayOut(
        date=day,
        off=off,
        off_name=public_holiday(day)
        if off == "public"
        else holiday.name
        if off == "school" and holiday
        else "",
        wake=p.wake if p else None,
        leave=p.leave if p else None,
        steps=[StepOut(id=s.step.id, color=s.color, start=s.start, end=s.end) for s in p.steps]
        if p
        else [],
        questions=[QuestionOut(icon=q.question.icon, at=q.at) for q in p.questions] if p else [],
    )


def show(conn: Connection, child_id: int, today: date) -> ChildOut:
    row = load(conn, child_id)
    r = Routine.model_validate(row.routine)
    s = stars.count(conn, row)
    last = conn.execute(
        select(mornings)
        .where(mornings.c.child_id == child_id)
        .order_by(mornings.c.day.desc())
        .limit(14)
    )
    extra = conn.execute(
        select(extra_stars)
        .where(extra_stars.c.child_id == child_id)
        .order_by(extra_stars.c.day.desc(), extra_stars.c.start.desc())
        .limit(14)
    )
    paired = conn.execute(
        select(devices).where(devices.c.child_id == child_id).order_by(devices.c.id)
    )
    return ChildOut(
        id=row.id,
        name=row.name,
        version=row.version,
        routine=r,
        days=[_day(today + timedelta(days=n), r) for n in range(PREVIEW_DAYS)],
        stars=s.stars,
        streak=s.streak,
        best=s.best,
        mornings=[
            MorningOut(date=m.day, star=m.star, finished_at=m.finished_at, source=m.source)
            for m in last
        ],
        extra_stars=[
            ExtraStarOut(date=x.day, name=x.name, start=x.start, finished_at=x.finished_at)
            for x in extra
        ],
        devices=[
            DeviceOut(
                id=d.id,
                name=d.name,
                app_version=d.app_version,
                paired_at=from_db(d.paired_at),
                last_seen_at=from_db(d.last_seen_at) if d.last_seen_at else None,
            )
            for d in paired
        ],
        watch_seen_at=from_db(row.watch_seen_at) if row.watch_seen_at else None,
        watch_current=row.watch_plan_id == watch.plan_for(r, today)[0],
    )


def save(conn: Connection, child_id: int, r: Routine) -> None:
    if full := too_full(r):
        raise ApiError(422, f"too_many_{full}")
    if starts_too_early(r):
        raise ApiError(422, "routine_starts_too_early")
    if overlap(r):
        raise ApiError(422, "routines_overlap")
    conn.execute(
        update(children)
        .where(children.c.id == child_id)
        .values(routine=r.model_dump(mode="json", by_alias=True), version=children.c.version + 1)
    )


@router.get("")
def list_children(conn: Conn, _: Any = Depends(require_admin)) -> list[ChildRef]:
    rows = conn.execute(select(children.c.id, children.c.name).order_by(children.c.id))
    return [ChildRef(id=r.id, name=r.name) for r in rows]


@router.post("", status_code=201)
def add_child(
    body: NameIn, conn: Conn, clock: Now, today: Today, _: Any = Depends(require_admin_csrf)
) -> ChildOut:
    begin_immediate(conn)
    if len(conn.execute(select(children.c.id)).all()) >= MAX_CHILDREN:
        raise ApiError(422, "too_many_children")
    child_id = insert_id(
        conn.execute(
            insert(children).values(
                name=body.name,
                routine=Routine().model_dump(mode="json", by_alias=True),
                created_at=to_db(clock.now()),
            )
        )
    )
    return show(conn, child_id, today)


@router.get("/{child_id}")
def get_child(child_id: int, conn: Conn, today: Today, _: Any = Depends(require_admin)) -> ChildOut:
    return show(conn, child_id, today)


@router.patch("/{child_id}")
def rename_child(
    child_id: int, body: NameIn, conn: Conn, today: Today, _: Any = Depends(require_admin_csrf)
) -> ChildOut:
    load(conn, child_id)
    conn.execute(update(children).where(children.c.id == child_id).values(name=body.name))
    return show(conn, child_id, today)


@router.delete("/{child_id}", status_code=204)
def delete_child(child_id: int, conn: Conn, _: Any = Depends(require_admin_csrf)) -> None:
    load(conn, child_id)
    conn.execute(delete(children).where(children.c.id == child_id))


@router.put("/{child_id}/routine")
def put_routine(
    child_id: int, body: RoutineIn, conn: Conn, today: Today, _: Any = Depends(require_admin_csrf)
) -> ChildOut:
    """Replace the routine. `version` is the one the change is based on: if someone else has
    saved in between, nothing is overwritten and the page has to load again."""
    begin_immediate(conn)
    if load(conn, child_id).version != body.version:
        raise ApiError(409, "changed_elsewhere")
    save(conn, child_id, body.routine)
    return show(conn, child_id, today)


def _add_holidays(
    conn: Connection, child_id: int, found: list[DateRange], today: date
) -> HolidaysOut:
    if found:
        begin_immediate(conn)
        r = Routine.model_validate(load(conn, child_id).routine)
        # The ones already there win, so a range the parent switched off stays off.
        merged = holidays.unique(r.school_holidays + found)
        save(conn, child_id, r.model_copy(update={"school_holidays": merged}))
    return HolidaysOut(found=len(found), child=show(conn, child_id, today))


@router.post("/{child_id}/holidays/download")
def download_holidays(
    child_id: int,
    request: Request,
    conn: Conn,
    today: Today,
    _: Any = Depends(require_admin_csrf),
) -> HolidaysOut:
    """Get the municipality's school holidays from zh.ch."""
    place = Routine.model_validate(load(conn, child_id).routine).municipality
    if not place.strip():
        raise ApiError(422, "no_municipality")
    # The download can take a while: don't hold the database meanwhile.
    conn.commit()
    try:
        found = holidays.download(place, today, request.app.state.holiday_transport)
    except holidays.HolidayError as e:
        log.warning("School holidays: %s", e)
        raise ApiError(502, "holidays_unavailable") from e
    return _add_holidays(conn, child_id, found.ranges, today)


@router.put("/{child_id}/holidays/file")
async def upload_holidays(
    child_id: int,
    request: Request,
    conn: Conn,
    today: Today,
    _: Any = Depends(require_admin_csrf),
) -> HolidaysOut:
    """The canton's XLSX file as the request body, for when the download doesn't work."""
    data = await request.body()

    def work() -> HolidaysOut:
        place = Routine.model_validate(load(conn, child_id).routine).municipality
        if not place.strip():
            raise ApiError(422, "no_municipality")
        try:
            found = holidays.from_xlsx(data, place)
        except holidays.HolidayError as e:
            raise ApiError(422, "holiday_file_unreadable") from e
        return _add_holidays(conn, child_id, found, today)

    return await run_in_threadpool(work)


@router.post("/{child_id}/stars")
def give_stars(
    child_id: int,
    body: StarsIn,
    conn: Conn,
    clock: Now,
    today: Today,
    _: Any = Depends(require_admin_csrf),
) -> ChildOut:
    stars.give(conn, load(conn, child_id), body.stars, clock)
    return show(conn, child_id, today)


@router.delete("/{child_id}/stars")
def reset_stars(
    child_id: int, conn: Conn, clock: Now, today: Today, _: Any = Depends(require_admin_csrf)
) -> ChildOut:
    stars.reset(conn, load(conn, child_id), today, clock)
    return show(conn, child_id, today)


@router.post("/{child_id}/pairing")
def pairing(
    child_id: int, conn: Conn, clock: Now, _: Any = Depends(require_admin_csrf)
) -> PairingOut:
    """A code for a tablet or a bridge app. It works once; a new one replaces the last."""
    begin_immediate(conn)
    load(conn, child_id)
    now = clock.now()
    conn.execute(
        delete(pairing_codes).where(
            (pairing_codes.c.expires_at <= to_db(now)) | (pairing_codes.c.child_id == child_id)
        )
    )
    taken = set(conn.execute(select(pairing_codes.c.code)).scalars())
    while (code := new_pairing_code()) in taken:
        pass
    expires = now + PAIRING_TTL
    conn.execute(
        insert(pairing_codes).values(code=code, child_id=child_id, expires_at=to_db(expires))
    )
    return PairingOut(code=code, expires_at=expires)


@router.delete("/{child_id}/devices/{device_id}")
def remove_device(
    child_id: int, device_id: int, conn: Conn, today: Today, _: Any = Depends(require_admin_csrf)
) -> ChildOut:
    """The device's access ends at once."""
    conn.execute(
        delete(devices).where((devices.c.id == device_id) & (devices.c.child_id == child_id))
    )
    return show(conn, child_id, today)
