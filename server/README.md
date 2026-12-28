# Morning Routine server

Keeps the children's routines, days off and stars, for the tablet app and the watch
([docdru/focuspinetime](https://github.com/docdru/focuspinetime)). Installation: [deploy/](../deploy/README.md).

```sh
uv sync
ADMIN_PASSWORD=dev-password DATA_DIR=./data uv run morningserver          # http://localhost:8080
uv run ruff check . && uv run ruff format --check . && uv run mypy && uv run pytest
```

- `routine.py`: the routine and the calendar rules, the same as `Settings.kt` and `Planner.kt` in the tablet app.
- `watch.py`: the watch's plan and result bytes. `watch_icons.json` and `tests/vectors/` are copies from the
  watch's repository (`protocol/`), where the format is described.
- `stars.py`: one star count per child, whether the morning was done on the watch or the tablet.
- `routes/device.py`: what tablets and the bridge app call, with the token from pairing.
- After changing tables in `db.py`, add a migration: `uv run alembic -c alembic.ini revision --autogenerate -m "…"`.
