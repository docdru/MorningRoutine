"""Shared FastAPI dependencies: database connection, clock, authentication."""

from collections.abc import Iterator
from dataclasses import dataclass
from datetime import date, timedelta

from fastapi import Depends, Request
from sqlalchemy import Connection, select, update

from morningserver.clock import Clock, to_db
from morningserver.config import Settings
from morningserver.db import admin_sessions, admin_users, connect, devices
from morningserver.errors import ApiError
from morningserver.security import hash_token, tokens_equal

SESSION_COOKIE = "mr_session"
CSRF_HEADER = "X-CSRF-Token"


def get_settings(request: Request) -> Settings:
    settings: Settings = request.app.state.settings
    return settings


def get_clock(request: Request) -> Clock:
    clock: Clock = request.app.state.clock
    return clock


def get_today(
    clock: Clock = Depends(get_clock), settings: Settings = Depends(get_settings)
) -> date:
    return clock.local(settings.zone).date()


def get_conn(request: Request) -> Iterator[Connection]:
    """The request's transaction. Always use it as ``Depends(get_conn, scope="function")``:
    with the default scope FastAPI commits only *after* the response has been sent, so a fast
    client's next request could miss the write."""
    yield from connect(request.app.state.engine)


@dataclass(frozen=True)
class Admin:
    user_id: int
    username: str
    session_id: int
    csrf_token: str
    locale: str | None


def require_admin(
    request: Request,
    conn: Connection = Depends(get_conn, scope="function"),
    clock: Clock = Depends(get_clock),
    settings: Settings = Depends(get_settings),
) -> Admin:
    token = request.cookies.get(SESSION_COOKIE)
    if not token:
        raise ApiError(401, "not_authenticated")
    row = conn.execute(
        select(
            admin_sessions.c.id,
            admin_sessions.c.csrf_token,
            admin_sessions.c.expires_at,
            admin_sessions.c.method,
            admin_sessions.c.sso_groups,
            admin_users.c.id.label("user_id"),
            admin_users.c.username,
            admin_users.c.locale,
        )
        .join(admin_users, admin_users.c.id == admin_sessions.c.user_id)
        .where(admin_sessions.c.token_hash == hash_token(token))
    ).first()
    if row is None or row.expires_at <= to_db(clock.now()):
        raise ApiError(401, "not_authenticated")
    # Single sign-on: password sessions no longer count, and an account taken off the allowed
    # lists loses access at its next request.
    if settings.oidc_enabled and (
        row.method != "sso" or not settings.oidc_allows(row.username, set(row.sso_groups or []))
    ):
        raise ApiError(401, "not_authenticated")
    return Admin(row.user_id, row.username, row.id, row.csrf_token, row.locale)


def require_admin_csrf(request: Request, admin: Admin = Depends(require_admin)) -> Admin:
    """Admin + CSRF header for every state-changing admin request."""
    sent = request.headers.get(CSRF_HEADER, "")
    if not sent or not tokens_equal(sent, admin.csrf_token):
        raise ApiError(403, "csrf_failed")
    return admin


@dataclass(frozen=True)
class Device:
    id: int
    child_id: int


LAST_SEEN_RESOLUTION = timedelta(seconds=60)


def require_device(
    request: Request,
    conn: Connection = Depends(get_conn, scope="function"),
    clock: Clock = Depends(get_clock),
) -> Device:
    scheme, _, token = request.headers.get("Authorization", "").partition(" ")
    if scheme.lower() != "bearer" or not token:
        raise ApiError(401, "not_authenticated")
    row = conn.execute(
        select(devices).where(devices.c.token_hash == hash_token(token.strip()))
    ).first()
    if row is None:
        raise ApiError(401, "device_unknown")
    now = to_db(clock.now())
    if row.last_seen_at is None or now - row.last_seen_at >= LAST_SEEN_RESOLUTION:
        conn.execute(update(devices).where(devices.c.id == row.id).values(last_seen_at=now))
    return Device(row.id, row.child_id)
