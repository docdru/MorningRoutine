from collections.abc import Iterator
from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from morningserver.clock import FixedClock
from morningserver.config import Settings
from morningserver.main import create_app

PASSWORD = "correct horse battery staple"


@pytest.fixture
def clock() -> FixedClock:
    # Sunday evening before an ordinary school week
    return FixedClock(datetime(2027, 1, 10, 18, 0, tzinfo=ZoneInfo("Europe/Zurich")))


@pytest.fixture
def settings(tmp_path: Path) -> Settings:
    return Settings(data_dir=tmp_path, tz="Europe/Zurich", admin_password=PASSWORD)


@pytest.fixture
def app(settings: Settings, clock: FixedClock) -> FastAPI:
    return create_app(settings, clock)


@pytest.fixture
def client(app: FastAPI) -> Iterator[TestClient]:
    with TestClient(app) as c:
        yield c


@pytest.fixture
def admin(client: TestClient) -> TestClient:
    r = client.post("/api/admin/login", json={"username": "admin", "password": PASSWORD})
    assert r.status_code == 200, r.text
    client.headers["X-CSRF-Token"] = r.json()["csrf_token"]
    return client


@pytest.fixture
def child(admin: TestClient) -> str:
    """The address of a new child, Alice."""
    r = admin.post("/api/admin/children", json={"name": "Alice"})
    assert r.status_code == 201, r.text
    return f"/api/admin/children/{r.json()['id']}"


def pair(client: TestClient, child: str) -> dict[str, str]:
    """Headers of a newly paired device."""
    code = client.post(f"{child}/pairing").json()["code"]
    r = client.post("/api/device/pair", json={"code": code, "name": "Tablet"})
    assert r.status_code == 200, r.text
    return {"Authorization": f"Bearer {r.json()['token']}"}
