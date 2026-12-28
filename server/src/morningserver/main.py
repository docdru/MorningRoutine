"""FastAPI application factory."""

from collections.abc import Awaitable, Callable

import httpx
from fastapi import FastAPI, Request, Response
from fastapi.responses import JSONResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

from morningserver import __version__, running_version
from morningserver.bootstrap import bootstrap
from morningserver.clock import Clock
from morningserver.config import Settings, get_settings
from morningserver.db import make_engine, migrate
from morningserver.errors import install_error_handler
from morningserver.limits import BodyLimitMiddleware
from morningserver.oidc import OidcClient
from morningserver.routes import admin_auth, children, device
from morningserver.security import RateLimiter


class Health(BaseModel):
    status: str
    version: str


def create_app(
    settings: Settings | None = None,
    clock: Clock | None = None,
    holiday_transport: httpx.BaseTransport | None = None,
) -> FastAPI:
    settings = settings or get_settings()
    clock = clock or Clock()
    engine = make_engine(settings.db_path)
    migrate(engine)
    bootstrap(engine, settings, clock)

    app = FastAPI(title="Morning Routine", version=__version__, docs_url=None, redoc_url=None)
    app.state.settings = settings
    app.state.clock = clock
    app.state.engine = engine
    app.state.holiday_transport = holiday_transport  # tests pass an httpx.MockTransport
    app.state.oidc = OidcClient(settings)
    app.state.login_limiter = RateLimiter(limit=5, window=60)
    app.state.pair_limiter = RateLimiter(limit=5, window=60)
    # Wrong pairing codes from all addresses together: 200 guesses in a code's 10 minutes.
    app.state.pair_failure_limiter = RateLimiter(limit=20, window=60)
    install_error_handler(app)
    app.add_middleware(BodyLimitMiddleware)

    @app.get("/healthz", tags=["meta"])
    def healthz() -> Health:
        return Health(status="ok", version=running_version())

    @app.middleware("http")
    async def headers(
        request: Request, call_next: Callable[[Request], Awaitable[Response]]
    ) -> Response:
        response = await call_next(request)
        if request.url.path.startswith("/api/"):
            response.headers["Cache-Control"] = "no-store"
        response.headers.setdefault("X-Content-Type-Options", "nosniff")
        response.headers.setdefault("X-Frame-Options", "DENY")
        response.headers.setdefault("Referrer-Policy", "same-origin")
        return response

    for module in (admin_auth, children, device):
        app.include_router(module.router)

    @app.api_route("/api/{_:path}", methods=["GET", "POST", "PUT"], include_in_schema=False)
    def unknown(_: str) -> JSONResponse:
        return JSONResponse({"reason": "not_found", "params": {}}, status_code=404)

    # The admin page is mounted last so API routes always win.
    if settings.admin_dist is not None and settings.admin_dist.is_dir():
        app.mount("/", StaticFiles(directory=settings.admin_dist, html=True), name="admin")
    return app
