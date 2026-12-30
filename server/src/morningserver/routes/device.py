"""What tablets and the watch's bridge app use, with the token they got when they were paired."""

import asyncio
import base64
import binascii
from datetime import date, timedelta
from typing import Annotated

from fastapi import APIRouter, Depends, Query, Request
from pydantic import BaseModel, Field, StringConstraints
from sqlalchemy import Connection, Engine, delete, insert, select, update
from starlette.concurrency import run_in_threadpool

from morningserver import stars, taps, watch
from morningserver.clock import Clock, to_db
from morningserver.db import begin_immediate, children, devices, pairing_codes
from morningserver.deps import Device, get_clock, get_conn, get_today, require_device
from morningserver.errors import ApiError
from morningserver.routes.children import load, save
from morningserver.routine import Minute, Routine, plan
from morningserver.security import RateLimiter, hash_token, new_token

router = APIRouter(prefix="/api/device", tags=["device"])

Conn = Annotated[Connection, Depends(get_conn, scope="function")]
Now = Annotated[Clock, Depends(get_clock)]
Today = Annotated[date, Depends(get_today)]
Me = Annotated[Device, Depends(require_device)]
WAIT_SECONDS = 50  # shorter than nginx's and most mobile networks' limit of 60
TapsQuery = Annotated[str | None, Query(alias="taps")]
Text = Annotated[str, StringConstraints(strip_whitespace=True, max_length=80)]


class PairIn(BaseModel):
    code: Annotated[str, Field(pattern=r"^\d{6}$")]
    name: Text = ""
    app_version: Text = ""


class PairOut(BaseModel):
    token: str
    child: str
    untouched: bool  # nothing set up on the server yet: a tablet may hand over its routine


class StarsOut(BaseModel):
    stars: int
    streak: int
    best: int


class StateOut(BaseModel):
    child: str
    version: int
    routine: Routine
    stars: StarsOut
    finished_today: bool  # on this or another device
    done_today: list[str]  # steps and questions, see taps.py
    watch_asks: list[str]  # steps and questions that the tablet leaves to the watch
    revision: str  # for the next /wait
    taps: str  # for the next /wait


class MorningIn(BaseModel):
    """A morning that is over: the child tapped the way out of the door."""

    date: date
    star: bool
    finished_at: Minute | None = None


class RewardsIn(BaseModel):
    stars: Annotated[int, Field(ge=0, le=100_000)] = 0
    streak: Annotated[int, Field(ge=0, le=100_000)] = 0
    best: Annotated[int, Field(ge=0, le=100_000)] = 0
    history: Annotated[list[date], Field(max_length=100)] = []  # days with a star


class HandoverIn(BaseModel):
    routine: Routine
    rewards: RewardsIn = RewardsIn()


class RevisionOut(BaseModel):
    revision: str
    taps: str


class TabletTapsIn(BaseModel):
    date: date
    done: Annotated[list[Text], Field(max_length=100)]


class ProgressIn(BaseModel):
    """The running routine on the watch (its progress characteristic)."""

    plan_id: Annotated[int, Field(ge=0, le=0xFFFFFFFF)]
    connected: bool = True  # False = the bridge lost it
    date: Annotated[int, Field(ge=0, le=0xFFFF)] = 0  # days since 1970, 0 = no routine runs
    done: Annotated[int, Field(ge=0, le=0xFFFFFFFF)] = 0  # bits of steps and questions
    asking: Annotated[int, Field(ge=0, le=0xFF)] = 0xFF  # 0xFF = nothing
    charging: bool = False


class ProgressOut(BaseModel):
    """What should be done on the watch. The bridge writes it if it has more bits."""

    done: int
    taps: str  # for the next /wait


class WatchIn(BaseModel):
    plan_id: Annotated[int, Field(ge=0, le=0xFFFFFFFF)]  # the plan the watch has now
    results: Annotated[str, Field(max_length=4096)] = ""  # the results characteristic, base64


class WatchOut(BaseModel):
    """What the watch should have. The bridge writes the plan if its id is another one, and the
    stars if they differ from the watch's."""

    child: str
    plan_id: int
    plan: str  # base64
    stars: int
    streak: int
    revision: str  # for the next /wait


def _count(conn: Connection, child_id: int) -> StarsOut:
    s = stars.count(conn, load(conn, child_id))
    return StarsOut(stars=s.stars, streak=s.streak, best=s.best)


@router.post("/pair")
def pair(body: PairIn, request: Request, conn: Conn, clock: Now) -> PairOut:
    mine: RateLimiter = request.app.state.pair_limiter
    wrong: RateLimiter = request.app.state.pair_failure_limiter
    address = request.client.host if request.client else "unknown"
    if wrong.full("all") or not mine.hit(address):
        raise ApiError(429, "rate_limited")
    begin_immediate(conn)
    row = conn.execute(
        select(pairing_codes).where(
            pairing_codes.c.code == body.code, pairing_codes.c.expires_at > to_db(clock.now())
        )
    ).first()
    if row is None:
        wrong.hit("all")
        raise ApiError(401, "wrong_code")
    conn.execute(delete(pairing_codes).where(pairing_codes.c.code == body.code))
    token = new_token()
    conn.execute(
        insert(devices).values(
            child_id=row.child_id,
            name=body.name,
            app_version=body.app_version,
            token_hash=hash_token(token),
            paired_at=to_db(clock.now()),
        )
    )
    child = load(conn, row.child_id)
    return PairOut(token=token, child=child.name, untouched=child.version == 0)


@router.delete("/pair", status_code=204)
def unpair(me: Me, conn: Conn) -> None:
    conn.execute(delete(devices).where(devices.c.id == me.id))


@router.get("/state")
def state(me: Me, conn: Conn, clock: Now, today: Today) -> StateOut:
    child = load(conn, me.child_id)
    tapped = taps.read(conn, me.child_id, today, clock)
    p = plan(today, Routine.model_validate(child.routine))
    return StateOut(
        child=child.name,
        version=child.version,
        routine=Routine.model_validate(child.routine),
        stars=_count(conn, me.child_id),
        finished_today=stars.finished(conn, me.child_id, today),
        done_today=tapped.done,
        watch_asks=list(taps.names(p).values()) if tapped.watch_asks and p else [],
        taps=taps.token(conn, me.child_id, today, clock),
        revision=_revision(conn, me.child_id, today),
    )


def _revision(conn: Connection, child_id: int, today: date) -> str:
    """Changes with everything a watch or tablet has to know: routine, stars, the day, and
    whether its morning is over."""
    child = load(conn, child_id)
    s = stars.count(conn, child)
    over = int(stars.finished(conn, child_id, today))
    return f"{today}.{child.version}.{s.stars}.{s.streak}.{over}"


@router.get("/wait")
async def wait(request: Request, revision: str = "", taps_: TapsQuery = None) -> RevisionOut:
    """Answers as soon as the revision (or taps, if given) is another one than the device knows,
    or after a while with the same one. This is how a change on the admin page gets to the watch
    at once, and a tap on the watch to the tablet."""
    engine: Engine = request.app.state.engine
    clock: Clock = request.app.state.clock

    def look() -> RevisionOut:
        # A transaction of its own each time, so that a waiting device holds nothing.
        with engine.begin() as conn:
            me = require_device(request, conn, clock)
            today = get_today(clock, request.app.state.settings)
            return RevisionOut(
                revision=_revision(conn, me.child_id, today),
                taps=taps.token(conn, me.child_id, today, clock),
            )

    for _ in range(WAIT_SECONDS):
        now = await run_in_threadpool(look)
        if now.revision != revision or taps_ not in (None, now.taps):
            break
        if await request.is_disconnected():
            break
        await asyncio.sleep(1)
    return now


@router.post("/handover")
def handover(body: HandoverIn, me: Me, conn: Conn, clock: Now, today: Today) -> StateOut:
    """A tablet that was used before brings its routine and stars along. Only for a child whose
    routine was never changed here, so nothing is overwritten."""
    begin_immediate(conn)
    child = load(conn, me.child_id)
    if child.version != 0:
        raise ApiError(409, "already_set_up")
    save(conn, me.child_id, body.routine)
    before = stars.count(conn, child)
    old = body.rewards
    days = sorted({d for d in old.history if today - stars.OLDEST <= d <= today})
    for day in days:
        stars.record(conn, me.child_id, today, "tablet", day, True, None)
    added = stars.count(conn, child).stars - before.stars
    stars.change(conn, me.child_id, old.stars - added, "import", clock)
    # The history has no mornings without a star, so the tablet's streak says where it began.
    if days:
        begins = days[-old.streak] if 0 < old.streak <= len(days) else days[0]
        if old.streak == 0:
            begins = days[-1] + timedelta(days=1)
        conn.execute(
            update(children)
            .where(children.c.id == me.child_id)
            .values(streak_from=begins.isoformat(), best_streak=old.best)
        )
    elif old.best:
        conn.execute(
            update(children).where(children.c.id == me.child_id).values(best_streak=old.best)
        )
    return state(me, conn, clock, today)


@router.post("/mornings")
def report(body: list[MorningIn], me: Me, conn: Conn, today: Today) -> StarsOut:
    """Finished mornings on the tablet. Sending one twice is fine."""
    if len(body) > 100:
        raise ApiError(422, "too_many_mornings")
    for m in body:
        stars.record(conn, me.child_id, today, "tablet", m.date, m.star, m.finished_at)
    return _count(conn, me.child_id)


def _extra_name(routine: Routine, r: watch.Result) -> str:
    """Several can begin at the same time, on different weekdays. If none runs on that day any
    more, it was changed since then."""
    same = [x for x in routine.extras if x.span()[0] == r.start]
    on_day = [x for x in same if x.runs_on(r.day.isoweekday())]
    return next((x.name for x in on_day + same), "")


@router.post("/watch")
def sync_watch(body: WatchIn, me: Me, conn: Conn, clock: Now, today: Today) -> WatchOut:
    """One round with the watch: its results in, the plan and stars it should have out."""
    try:
        results = watch.decode_results(base64.b64decode(body.results, validate=True))
    except (binascii.Error, ValueError, OverflowError) as e:
        raise ApiError(422, "bad_results") from e
    routine = Routine.model_validate(load(conn, me.child_id).routine)
    for r in results:
        if not (r.finished or r.star):
            continue  # it still runs or was missed
        if r.morning:
            stars.record(conn, me.child_id, today, "watch", r.day, r.star, r.finished_at)
        elif r.star:
            name = _extra_name(routine, r)
            stars.record_extra(conn, me.child_id, today, r.day, r.start, name, r.finished_at)
    conn.execute(
        update(children)
        .where(children.c.id == me.child_id)
        .values(watch_seen_at=to_db(clock.now()), watch_plan_id=body.plan_id)
    )
    child = load(conn, me.child_id)
    plan_id, plan = watch.plan_for(Routine.model_validate(child.routine), today)
    s = stars.count(conn, child)
    return WatchOut(
        child=child.name,
        plan_id=plan_id,
        plan=base64.b64encode(plan).decode(),
        stars=s.stars,
        streak=s.streak,
        revision=_revision(conn, me.child_id, today),
    )


@router.post("/taps")
def tablet_taps(body: TabletTapsIn, me: Me, conn: Conn, clock: Now, today: Today) -> StateOut:
    """What was tapped on the tablet this morning. Sending it twice is fine."""
    if body.date == today:
        taps.from_tablet(conn, me.child_id, today, body.done)
    return state(me, conn, clock, today)


@router.post("/watch/progress")
def watch_progress(body: ProgressIn, me: Me, conn: Conn, clock: Now, today: Today) -> ProgressOut:
    """What was tapped on the watch. Its bits only mean something with the plan it has, so
    with an old plan they are left alone until the bridge has written the new one."""
    done = body.done
    routine = Routine.model_validate(load(conn, me.child_id).routine)
    p = plan(today, routine)
    runs = body.date == (today - watch.EPOCH).days
    if not body.connected or not runs or p is None or not p.steps:
        taps.watch_gone(conn, me.child_id, today)
    elif body.plan_id == watch.plan_for(routine, today)[0]:
        asking = None if body.asking == 0xFF else body.asking
        done = taps.from_watch(conn, me.child_id, p, body.done, asking, not body.charging, clock)
    return ProgressOut(done=done, taps=taps.token(conn, me.child_id, today, clock))
