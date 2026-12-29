"""Database: SQLite through SQLAlchemy Core.

The tables here describe the *current* schema. Changes to them always come with an Alembic
migration in ``migrations/versions``.
"""

import sqlite3
from collections.abc import Iterator
from pathlib import Path
from typing import Any, cast

from alembic import command
from alembic.config import Config as AlembicConfig
from sqlalchemy import (
    JSON,
    Boolean,
    Column,
    Connection,
    CursorResult,
    DateTime,
    Engine,
    ForeignKey,
    Integer,
    MetaData,
    String,
    Table,
    UniqueConstraint,
    create_engine,
    event,
)

metadata = MetaData()

children = Table(
    "children",
    metadata,
    Column("id", Integer, primary_key=True),
    Column("name", String, nullable=False),
    Column("routine", JSON, nullable=False),  # routine.Routine
    # Counts every change of the routine. 0 = never changed, so a tablet may hand over its own.
    Column("version", Integer, nullable=False, server_default="0"),
    # The streak counts mornings from this day on ("" = all); best is kept when it restarts.
    Column("streak_from", String, nullable=False, server_default=""),
    Column("best_streak", Integer, nullable=False, server_default="0"),
    # What the watch had when a bridge last reached it.
    Column("watch_seen_at", DateTime),
    Column("watch_plan_id", Integer),
    Column("created_at", DateTime, nullable=False),
)

# One row per child and day, from the watch, the tablet or both.
mornings = Table(
    "mornings",
    metadata,
    Column("id", Integer, primary_key=True),
    Column("child_id", Integer, ForeignKey("children.id", ondelete="CASCADE"), nullable=False),
    Column("day", String, nullable=False),  # yyyy-MM-dd
    Column("star", Boolean, nullable=False),
    Column("finished", Boolean, nullable=False),
    Column("finished_at", Integer),  # minutes after midnight
    Column("source", String, nullable=False),  # watch | tablet
    UniqueConstraint("child_id", "day"),
)

# Stars for the other routines and the checklists, which only the watch has. One per day and start.
extra_stars = Table(
    "extra_stars",
    metadata,
    Column("id", Integer, primary_key=True),
    Column("child_id", Integer, ForeignKey("children.id", ondelete="CASCADE"), nullable=False),
    Column("day", String, nullable=False),  # yyyy-MM-dd
    Column("start", Integer, nullable=False),  # minutes after midnight
    Column("name", String, nullable=False),  # as it was called then
    Column("finished_at", Integer),  # minutes after midnight
    UniqueConstraint("child_id", "day", "start"),
)

# What was tapped this morning, one row per child, see taps.py.
taps = Table(
    "taps",
    metadata,
    Column("child_id", Integer, ForeignKey("children.id", ondelete="CASCADE"), primary_key=True),
    Column("day", String, nullable=False),  # yyyy-MM-dd
    Column("done", JSON, nullable=False),  # names of steps and questions
    Column("watch_at", DateTime),  # last heard of the watch, null = it doesn't ask
    Column("asking", String, nullable=False, server_default=""),
    Column("asking_since", DateTime),
)

# Stars given or taken by a parent, and the ones a tablet had before it was connected.
star_changes = Table(
    "star_changes",
    metadata,
    Column("id", Integer, primary_key=True),
    Column("child_id", Integer, ForeignKey("children.id", ondelete="CASCADE"), nullable=False),
    Column("stars", Integer, nullable=False),
    Column("reason", String, nullable=False),  # parent | reset | import
    Column("created_at", DateTime, nullable=False),
)

devices = Table(
    "devices",
    metadata,
    Column("id", Integer, primary_key=True),
    Column("child_id", Integer, ForeignKey("children.id", ondelete="CASCADE"), nullable=False),
    Column("name", String, nullable=False),
    Column("token_hash", String, nullable=False, unique=True),
    Column("app_version", String, nullable=False, server_default=""),
    Column("paired_at", DateTime, nullable=False),
    Column("last_seen_at", DateTime),
)

pairing_codes = Table(
    "pairing_codes",
    metadata,
    Column("code", String, primary_key=True),
    Column("child_id", Integer, ForeignKey("children.id", ondelete="CASCADE"), nullable=False),
    Column("expires_at", DateTime, nullable=False),
)

admin_users = Table(
    "admin_users",
    metadata,
    Column("id", Integer, primary_key=True),
    Column("username", String, nullable=False, unique=True),
    Column("password_hash", String, nullable=False),
    Column("locale", String),  # NULL = follow the browser
    Column("created_at", DateTime, nullable=False),
)

admin_sessions = Table(
    "admin_sessions",
    metadata,
    Column("id", Integer, primary_key=True),
    Column("user_id", Integer, ForeignKey("admin_users.id", ondelete="CASCADE"), nullable=False),
    Column("token_hash", String, nullable=False, unique=True),
    Column("csrf_token", String, nullable=False),
    Column("created_at", DateTime, nullable=False),
    Column("expires_at", DateTime, nullable=False),
    # With single sign-on on, only "sso" sessions count, checked against the allowed accounts.
    Column("method", String, nullable=False, server_default="password"),
    Column("sso_groups", JSON),
)

MIGRATIONS_DIR = Path(__file__).parent / "migrations"


def make_engine(db_path: Path) -> Engine:
    db_path.parent.mkdir(parents=True, exist_ok=True)
    engine = create_engine(f"sqlite:///{db_path}", connect_args={"check_same_thread": False})

    @event.listens_for(engine, "connect")
    def _pragmas(dbapi_conn: Any, _record: Any) -> None:
        cur = dbapi_conn.cursor()
        cur.execute("PRAGMA foreign_keys=ON")
        cur.execute("PRAGMA journal_mode=WAL")
        cur.execute("PRAGMA busy_timeout=5000")
        cur.close()

    return engine


def migrate(engine: Engine) -> None:
    """Bring the database to the newest schema (alembic upgrade head)."""
    cfg = AlembicConfig()
    cfg.set_main_option("script_location", str(MIGRATIONS_DIR))
    with engine.begin() as conn:
        cfg.attributes["connection"] = conn
        command.upgrade(cfg, "head")


def insert_id(result: CursorResult[Any]) -> int:
    pk = result.inserted_primary_key
    if pk is None:  # pragma: no cover - only for INSERTs without a primary key
        raise RuntimeError("no primary key returned")
    return int(pk[0])


def connect(engine: Engine) -> Iterator[Connection]:
    """One transaction per request: committed on success, rolled back on error."""
    with engine.connect() as conn:
        try:
            yield conn
        except BaseException:
            conn.rollback()
            raise
        conn.commit()


def begin_immediate(conn: Connection) -> None:
    """Take SQLite's write lock now, for a read-check-write step that must be atomic."""
    dbapi = cast(sqlite3.Connection, conn.connection.dbapi_connection)
    if not dbapi.in_transaction:
        conn.exec_driver_sql("BEGIN IMMEDIATE")
