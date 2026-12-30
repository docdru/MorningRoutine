import base64
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime
from zoneinfo import ZoneInfo

import httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from pydantic import ValidationError

from morningserver.clock import FixedClock
from morningserver.config import Settings
from morningserver.main import create_app
from morningserver.watch import RESULT

from .conftest import PASSWORD, pair

ZURICH = ZoneInfo("Europe/Zurich")


def _result(day: date, star: bool, finished: bool = True) -> bytes:
    n = (day - date(1970, 1, 1)).days
    return RESULT.pack(n, 420, 6, star | finished << 1, 63, 468 if finished else 0xFFFF)


def _sync(client: TestClient, device: dict[str, str], *results: bytes) -> dict[str, object]:
    body = {"plan_id": 0, "results": base64.b64encode(b"".join(results)).decode()}
    r = client.post("/api/device/watch", json=body, headers=device)
    assert r.status_code == 200, r.text
    out: dict[str, object] = r.json()
    return out


def test_everything_needs_a_login(client: TestClient) -> None:
    assert client.get("/healthz").json()["status"] == "ok"
    paths = [
        (method.upper(), path.replace("{child_id}", "1").replace("{device_id}", "1"))
        for path, methods in client.get("/openapi.json").json()["paths"].items()
        for method in methods
        if path not in ("/healthz", "/api/admin/login", "/api/admin/auth", "/api/device/pair")
    ]
    paths.append(("DELETE", "/api/device/pair"))
    assert len(paths) > 15
    for method, path in paths:
        assert client.request(method, path, json={}).status_code == 401, (method, path)


def test_csrf_and_wrong_password(client: TestClient) -> None:
    bad = {"username": "admin", "password": "x"}
    assert client.post("/api/admin/login", json=bad).status_code == 401
    good = {"username": "admin", "password": PASSWORD}
    assert client.post("/api/admin/login", json=good).status_code == 200
    r = client.post("/api/admin/children", json={"name": "Alice"})
    assert (r.status_code, r.json()["reason"]) == (403, "csrf_failed")


def test_change_the_routine(admin: TestClient, child: str) -> None:
    c = admin.get(child).json()
    assert (c["name"], c["version"], c["stars"]) == ("Alice", 0, 0)
    assert [d["off"] for d in c["days"]][:7] == ["weekday", "", "", "", "", "", "weekday"]
    r = c["routine"]
    r["steps"][0]["minutes"] = 12
    saved = admin.put(f"{child}/routine", json={"version": 0, "routine": r})
    assert saved.status_code == 200, saved.text
    assert saved.json()["version"] == 1
    assert saved.json()["days"][1]["steps"][0]["start"] == 423
    stale = admin.put(f"{child}/routine", json={"version": 0, "routine": r})
    assert (stale.status_code, stale.json()["reason"]) == (409, "changed_elsewhere")
    step = {"icon": "📚", "minutes": 1}
    r["steps"] += [step | {"id": f"x{i}"} for i in range(8)]
    full = admin.put(f"{child}/routine", json={"version": 1, "routine": r})
    assert (full.status_code, full.json()["reason"]) == (422, "too_many_steps")
    r["steps"][1]["id"] = r["steps"][0]["id"]
    same = admin.put(f"{child}/routine", json={"version": 1, "routine": r})
    assert same.status_code == 422


def test_children_are_separate(admin: TestClient, child: str) -> None:
    bob = admin.post("/api/admin/children", json={"name": " Bob "}).json()
    assert bob["name"] == "Bob"
    other = f"/api/admin/children/{bob['id']}"
    device = pair(admin, child)
    assert admin.get("/api/device/state", headers=device).json()["child"] == "Alice"
    device_id = admin.get(child).json()["devices"][0]["id"]
    admin.delete(f"{other}/devices/{device_id}")  # not Bob's
    assert admin.get("/api/device/state", headers=device).status_code == 200
    admin.post(f"{other}/stars", json={"stars": 2})
    assert admin.get(child).json()["stars"] == 0
    assert admin.patch(child, json={"name": "Carol"}).json()["name"] == "Carol"
    assert admin.delete(child).status_code == 204
    assert admin.get("/api/device/state", headers=device).status_code == 401
    assert [c["name"] for c in admin.get("/api/admin/children").json()] == ["Bob"]


def test_pairing(admin: TestClient, child: str, clock: FixedClock) -> None:
    code = admin.post(f"{child}/pairing").json()["code"]
    first = admin.post("/api/device/pair", json={"code": code})
    assert first.json()["untouched"] is True
    again = admin.post("/api/device/pair", json={"code": code})
    assert (again.status_code, again.json()["reason"]) == (401, "wrong_code")
    code = admin.post(f"{child}/pairing").json()["code"]
    clock.advance(minutes=11)
    admin.app.state.pair_limiter = type(admin.app.state.pair_limiter)(9, 60)  # type: ignore[attr-defined]
    assert admin.post("/api/device/pair", json={"code": code}).status_code == 401
    device = {"Authorization": f"Bearer {first.json()['token']}"}
    device_id = admin.get(child).json()["devices"][0]["id"]
    assert admin.delete(f"{child}/devices/{device_id}").json()["devices"] == []
    assert admin.get("/api/device/state", headers=device).status_code == 401


def test_pairing_codes_cant_be_guessed(client: TestClient) -> None:
    tries = [client.post("/api/device/pair", json={"code": "000000"}) for _ in range(6)]
    assert [t.status_code for t in tries] == [401] * 5 + [429]


def test_one_star_for_watch_and_tablet(admin: TestClient, child: str, clock: FixedClock) -> None:
    clock.advance(hours=13)  # Monday morning
    tablet, bridge = pair(admin, child), pair(admin, child)
    clock.set(datetime(2027, 1, 13, 9, 0, tzinfo=ZURICH))
    monday, tuesday, wednesday = (date(2027, 1, d) for d in (11, 12, 13))
    out = _sync(admin, bridge, _result(monday, True), _result(tuesday, False, finished=False))
    assert (out["stars"], out["streak"]) == (1, 1)
    # The same results come again with every sync; the tablet saw Monday too, and Tuesday.
    for _ in range(2):
        _sync(admin, bridge, _result(monday, True), _result(tuesday, False, finished=False))
    mornings = [
        {"date": "2027-01-11", "star": False, "finished_at": 480},
        {"date": "2027-01-12", "star": True, "finished_at": 465},
        {"date": "2027-01-14", "star": True},  # tomorrow: a wrong clock
        {"date": "2025-01-14", "star": True},
    ]
    r = admin.post("/api/device/mornings", json=mornings, headers=tablet)
    assert r.json() == {"stars": 2, "streak": 2, "best": 2}
    out = _sync(admin, bridge, _result(wednesday, False))
    assert (out["stars"], out["streak"]) == (2, 0)
    c = admin.get(child).json()
    assert [(m["date"], m["star"], m["source"]) for m in c["mornings"]] == [
        ("2027-01-13", False, "watch"),
        ("2027-01-12", True, "tablet"),
        ("2027-01-11", True, "watch"),
    ]
    assert c["best"] == 2


def test_stars_for_other_routines(admin: TestClient, child: str, clock: FixedClock) -> None:
    bridge = pair(admin, child)
    state = admin.get(child).json()
    bag = {"id": "a", "name": "Bag", "kind": "checklist", "start": 960, "end": 1080}
    bag["steps"] = [{"id": "books", "icon": "📚"}]
    body = {"version": state["version"], "routine": state["routine"] | {"extras": [bag]}}
    assert admin.put(f"{child}/routine", json=body).status_code == 200
    clock.set(datetime(2027, 1, 12, 20, 0, tzinfo=ZURICH))
    n = (date(2027, 1, 12) - date(1970, 1, 1)).days
    done = RESULT.pack(n, 960, 1, 7, 1, 990)
    late = RESULT.pack(n, 1155, 3, 6, 7, 1175)
    ahead = RESULT.pack(n + 1, 960, 1, 7, 1, 990)
    for _ in range(2):  # results repeat
        out = _sync(admin, bridge, _result(date(2027, 1, 12), False), done, late, ahead)
        assert (out["stars"], out["streak"]) == (1, 0)
    c = admin.get(child).json()
    star = {"date": "2027-01-12", "name": "Bag", "start": 960, "finished_at": 990}
    assert c["extra_stars"] == [star]
    assert admin.delete(f"{child}/stars").json()["stars"] == 0
    assert _sync(admin, bridge, done)["stars"] == 0


def test_star_names_of_checklists_at_the_same_time(
    admin: TestClient, child: str, clock: FixedClock
) -> None:
    bridge = pair(admin, child)
    state = admin.get(child).json()
    steps = [{"id": "books", "icon": "📚"}]
    bag = {"kind": "checklist", "start": 960, "end": 1080, "steps": steps}
    monday = bag | {"id": "a", "name": "Swimming", "weekdays": [1]}
    tuesday = bag | {"id": "b", "name": "Music", "weekdays": [2]}
    body = {
        "version": state["version"],
        "routine": state["routine"] | {"extras": [monday, tuesday]},
    }
    assert admin.put(f"{child}/routine", json=body).status_code == 200
    clock.set(datetime(2027, 1, 13, 20, 0, tzinfo=ZURICH))
    n = (date(2027, 1, 11) - date(1970, 1, 1)).days
    _sync(admin, bridge, *(RESULT.pack(n + i, 960, 1, 7, 1, 990) for i in range(2)))
    names = [(x["date"], x["name"]) for x in admin.get(child).json()["extra_stars"]]
    assert names == [("2027-01-12", "Music"), ("2027-01-11", "Swimming")]


def test_parent_changes_stars(admin: TestClient, child: str, clock: FixedClock) -> None:
    bridge = pair(admin, child)
    clock.set(datetime(2027, 1, 12, 9, 0, tzinfo=ZURICH))
    monday, tuesday = _result(date(2027, 1, 11), True), _result(date(2027, 1, 12), True)
    _sync(admin, bridge, monday, tuesday)
    assert admin.post(f"{child}/stars", json={"stars": 1}).json()["stars"] == 3
    assert admin.post(f"{child}/stars", json={"stars": -9}).json()["stars"] == 0
    assert admin.post(f"{child}/stars", json={"stars": 2}).json()["stars"] == 2
    c = admin.delete(f"{child}/stars").json()
    assert (c["stars"], c["streak"], c["best"]) == (0, 0, 2)
    out = _sync(admin, bridge, monday, tuesday)  # old results don't bring them back
    assert (out["stars"], out["streak"]) == (0, 0)
    clock.advance(days=1)
    out = _sync(admin, bridge, _result(date(2027, 1, 13), True))
    assert (out["stars"], out["streak"]) == (1, 1)


@pytest.mark.parametrize("tz", ["Nowhere/Nowhere", "", "../etc"])
def test_an_unknown_time_zone_stops_the_server(tz: str) -> None:
    with pytest.raises(ValidationError, match="TZ is not a known time zone"):
        Settings(tz=tz)


def test_changes_at_the_same_time_all_count(admin: TestClient, child: str) -> None:
    with ThreadPoolExecutor(8) as pool:
        answers = pool.map(lambda _: admin.post(f"{child}/stars", json={"stars": 1}), range(24))
        assert {r.status_code for r in answers} == {200}
    assert admin.get(child).json()["stars"] == 24


def test_watch_gets_its_plan(admin: TestClient, child: str) -> None:
    bridge = pair(admin, child)
    out = _sync(admin, bridge)
    plan = base64.b64decode(str(out["plan"]))
    assert plan[:3] == b"FP\3"
    assert int.from_bytes(plan[4:8], "little") == out["plan_id"]
    assert admin.get(child).json()["watch_current"] is False
    body = {"plan_id": out["plan_id"], "results": ""}
    admin.post("/api/device/watch", json=body, headers=bridge)
    c = admin.get(child).json()
    assert c["watch_current"] is True and c["watch_seen_at"]
    bad = admin.post("/api/device/watch", json={"plan_id": 1, "results": "AAAA"}, headers=bridge)
    assert (bad.status_code, bad.json()["reason"]) == (422, "bad_results")


@pytest.mark.parametrize(("streak", "after_star"), [(2, 3), (0, 1), (9, 4)])
def test_tablet_brings_its_routine_and_stars(
    admin: TestClient, child: str, clock: FixedClock, streak: int, after_star: int
) -> None:
    tablet = pair(admin, child)
    routine = {"steps": [{"id": "door", "icon": "🚪", "minutes": 3}], "starGoal": 7}
    rewards = {
        "stars": 12,
        "streak": streak,
        "best": 9,
        "history": ["2027-01-06", "2027-01-07", "2027-01-08"],
    }
    body = {"routine": routine, "rewards": rewards}
    r = admin.post("/api/device/handover", json=body, headers=tablet)
    assert r.status_code == 200, r.text
    state = r.json()
    assert state["routine"]["starGoal"] == 7
    assert state["stars"] == {"stars": 12, "streak": min(streak, 3), "best": 9}
    again = admin.post("/api/device/handover", json=body, headers=tablet)
    assert (again.status_code, again.json()["reason"]) == (409, "already_set_up")
    clock.set(datetime(2027, 1, 11, 9, 0, tzinfo=ZURICH))
    out = _sync(admin, tablet, _result(date(2027, 1, 11), True))
    assert (out["stars"], out["streak"]) == (13, after_star)


def test_holidays(settings: Settings, clock: FixedClock) -> None:
    from .test_holidays import _sheet

    sheet = _sheet(["Gemeinde", "Sportferien"], ["Exampletown", "11.01.2027 - 15.01.2027"])
    up = True

    def answer(request: httpx.Request) -> httpx.Response:
        return httpx.Response(200, content=sheet) if up else httpx.Response(503)

    app = create_app(settings, clock, httpx.MockTransport(answer))
    with TestClient(app) as c:
        me = c.post("/api/admin/login", json={"username": "admin", "password": PASSWORD}).json()
        c.headers["X-CSRF-Token"] = me["csrf_token"]
        child = (
            f"/api/admin/children/{c.post('/api/admin/children', json={'name': 'A'}).json()['id']}"
        )
        r = c.post(f"{child}/holidays/download")
        assert (r.status_code, r.json()["reason"]) == (422, "no_municipality")
        routine = c.get(child).json()["routine"] | {"municipality": "Exampletown"}
        c.put(f"{child}/routine", json={"version": 0, "routine": routine})
        r = c.post(f"{child}/holidays/download")
        assert r.json()["found"] == 1
        got = r.json()["child"]
        assert (got["days"][1]["off"], got["days"][1]["off_name"]) == ("school", "Sportferien")
        assert got["days"][1]["steps"]  # what is left out is still shown
        # A range that was switched off stays off when it is imported again.
        got["routine"]["schoolHolidays"][0]["enabled"] = False
        c.put(f"{child}/routine", json={"version": got["version"], "routine": got["routine"]})
        r = c.put(f"{child}/holidays/file", content=sheet)
        assert r.json()["child"]["days"][1]["off"] == ""
        bad = c.put(f"{child}/holidays/file", content=b"x")
        assert (bad.status_code, bad.json()["reason"]) == (422, "holiday_file_unreadable")
        up = False
        r = c.post(f"{child}/holidays/download")
        assert (r.status_code, r.json()["reason"]) == (502, "holidays_unavailable")


def test_restart_keeps_everything(
    app: FastAPI, admin: TestClient, child: str, settings: Settings, clock: FixedClock
) -> None:
    device = pair(admin, child)
    with TestClient(create_app(settings, clock)) as c:
        assert c.get("/api/device/state", headers=device).json()["child"] == "Alice"


def test_large_bodies_and_unknown_paths(client: TestClient) -> None:
    r = client.post("/api/admin/login", content=b"x" * (2 * 1024 * 1024 + 1))
    assert r.status_code == 413
    assert client.get("/api/nothing").json()["reason"] == "not_found"


def test_waiting_for_a_change(admin: TestClient, child: str, clock: FixedClock) -> None:
    device = pair(admin, child)
    known = admin.get("/api/device/state", headers=device).json()["revision"]
    with ThreadPoolExecutor(1) as pool:
        waiting = pool.submit(
            admin.get, "/api/device/wait", params={"revision": known}, headers=device
        )
        with pytest.raises(TimeoutError):
            waiting.result(timeout=0.5)
        admin.post(f"{child}/stars", json={"stars": 1})
        new = waiting.result(timeout=5).json()["revision"]
    assert new != known
    assert _sync(admin, device)["revision"] == new
    clock.advance(days=1)  # a new day brings a new plan
    r = admin.get("/api/device/wait", params={"revision": new}, headers=device)
    assert r.json()["revision"] != new


def test_the_tablet_hears_that_the_watch_is_out_of_the_door(
    admin: TestClient, child: str, clock: FixedClock
) -> None:
    device = pair(admin, child)
    before = admin.get("/api/device/state", headers=device).json()
    assert before["finished_today"] is False
    # Too late for a star, so nothing else changes.
    _sync(admin, device, _result(clock.now().date(), star=False))
    after = admin.get("/api/device/state", headers=device).json()
    assert after["finished_today"] is True
    assert after["stars"] == before["stars"]
    assert after["revision"] != before["revision"]
    clock.advance(days=1)
    assert admin.get("/api/device/state", headers=device).json()["finished_today"] is False


def test_a_tap_counts_on_both(admin: TestClient, child: str, clock: FixedClock) -> None:
    clock.advance(hours=13)  # Monday morning
    tablet, bridge = pair(admin, child), pair(admin, child)
    today = clock.now().astimezone(ZURICH).date()
    plan_id = _sync(admin, bridge)["plan_id"]
    days = (today - date(1970, 1, 1)).days

    def progress(**more: object) -> dict[str, int]:
        body = {"plan_id": plan_id, "date": days} | more
        r = admin.post("/api/device/watch/progress", json=body, headers=bridge)
        assert r.status_code == 200, r.text
        out: dict[str, int] = r.json()
        return out

    def state() -> dict[str, object]:
        out: dict[str, object] = admin.get("/api/device/state", headers=tablet).json()
        return out

    steps = [s["id"] for s in state()["routine"]["steps"] if not s["weekdays"]]  # type: ignore[index]
    before = state()
    assert before["done_today"] == [] and before["watch_asks"] == []

    # Watch to tablet: the first step and the first question
    assert progress(done=1 | 1 << 12)["done"] == 1 | 1 << 12
    now = state()
    assert now["done_today"] == [steps[0], "q:dressed:underwear"]
    assert set(steps) < set(now["watch_asks"])  # type: ignore[call-overload]
    assert now["taps"] != before["taps"]
    assert now["revision"] == before["revision"]  # no reason to send the plan again

    # Tablet to watch
    body = {"date": str(today), "done": [steps[1], steps[0]]}
    assert admin.post("/api/device/taps", json=body, headers=tablet).status_code == 200
    r = progress(done=1 | 1 << 12)
    assert r["done"] == 0b11 | 1 << 12
    assert state()["taps"] == r["taps"]

    # An old plan's bits mean other steps
    assert progress(done=0b1000, plan_id=1)["done"] == 0b1000
    assert len(state()["done_today"]) == 3  # type: ignore[arg-type]

    # Out of the door on the tablet
    morning = [{"date": str(today), "star": True, "finished_at": 460}]
    admin.post("/api/device/mornings", json=morning, headers=tablet)
    assert progress()["done"] >> (len(steps) - 1) & 1

    clock.advance(days=1)
    assert state()["done_today"] == []


def test_only_one_device_asks(admin: TestClient, child: str, clock: FixedClock) -> None:
    clock.advance(hours=13)  # Monday morning
    device = pair(admin, child)
    plan_id = _sync(admin, device)["plan_id"]
    days = (clock.now().astimezone(ZURICH).date() - date(1970, 1, 1)).days

    def progress(**more: object) -> bool:
        body = {"plan_id": plan_id, "date": days} | more
        admin.post("/api/device/watch/progress", json=body, headers=device)
        return asks()

    def asks() -> bool:
        return bool(admin.get("/api/device/state", headers=device).json()["watch_asks"])

    assert progress()
    assert not progress(connected=False)
    assert not progress(charging=True)
    assert not progress(date=0)  # no routine runs there
    assert progress()
    clock.advance(seconds=80)  # nothing heard: out of reach, or the phone is off
    assert not asks()
    # Nobody answers the watch: the tablet asks too
    assert progress(asking=0)
    clock.advance(seconds=60)
    assert progress(asking=0)
    clock.advance(seconds=40)
    assert not progress(asking=0)
    assert progress(asking=1)


def test_routines_must_not_overlap(admin: TestClient, child: str) -> None:
    state = admin.get(child).json()
    bag = {"id": "a", "kind": "checklist", "start": 960, "end": 1080}
    bag["steps"] = [{"id": "books", "icon": "📚"}]

    def put(*extras: object) -> tuple[int, str]:
        body = {"version": state["version"], "routine": state["routine"] | {"extras": extras}}
        r = admin.put(f"{child}/routine", json=body)
        state.update(r.json() if r.status_code == 200 else {})
        return r.status_code, r.json().get("reason", "")

    assert put(bag) == (200, "")
    assert state["routine"]["extras"][0]["remindEvery"] == 0
    assert put(bag, bag | {"id": "b", "start": 1079, "end": 1100}) == (422, "routines_overlap")
    assert put(bag, bag | {"id": "b", "start": 1080, "end": 1100}) == (200, "")
    assert put(bag, bag | {"id": "b", "enabled": False}) == (200, "")
    assert put(bag | {"start": 430}) == (422, "routines_overlap")  # the morning
    assert put(bag | {"start": 1080})[0] == 422
    long = {"id": "night", "end": 30, "steps": [{"id": "x", "icon": "📚", "minutes": 31}]}
    assert put(long) == (422, "routine_starts_too_early")
    assert put(long | {"end": 31}) == (200, "")


def test_a_tap_ends_the_waiting(admin: TestClient, child: str, clock: FixedClock) -> None:
    device = pair(admin, child)
    known = admin.get("/api/device/state", headers=device).json()
    params = {"revision": known["revision"], "taps": known["taps"]}
    today = clock.now().astimezone(ZURICH).date()
    with ThreadPoolExecutor(1) as pool:
        waiting = pool.submit(admin.get, "/api/device/wait", params=params, headers=device)
        with pytest.raises(TimeoutError):
            waiting.result(timeout=0.5)
        body = {"date": str(today), "done": ["teeth"]}
        admin.post("/api/device/taps", json=body, headers=device)
        got = waiting.result(timeout=5).json()
    assert got["revision"] == known["revision"] and got["taps"] != known["taps"]
