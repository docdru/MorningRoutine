"""First-run setup: the admin account."""

import logging

from sqlalchemy import Engine, func, insert, select

from morningserver.clock import Clock, to_db
from morningserver.config import Settings
from morningserver.db import admin_users
from morningserver.security import hash_password

log = logging.getLogger("morningserver")

PLACEHOLDER_PASSWORDS = {"", "change-me"}


def bootstrap(engine: Engine, settings: Settings, clock: Clock) -> None:
    if settings.oidc_enabled:
        _check_oidc(settings)
        return  # sign-in goes through the provider; ADMIN_PASSWORD is not used
    with engine.begin() as conn:
        if conn.execute(select(func.count()).select_from(admin_users)).scalar_one() > 0:
            return
        if settings.admin_password in PLACEHOLDER_PASSWORDS:
            log.warning(
                "No admin account yet and ADMIN_PASSWORD is not set (or still 'change-me'). "
                "Set it in .env and restart to create the admin."
            )
            return
        conn.execute(
            insert(admin_users).values(
                username=settings.admin_user,
                password_hash=hash_password(settings.admin_password),
                created_at=to_db(clock.now()),
            )
        )
        log.info("Created the admin account")


def _check_oidc(settings: Settings) -> None:
    """Say at start-up what would make every single sign-on fail."""
    log.info("Single sign-on is on; the password login is off")
    if not settings.oidc_issuer.startswith("https://"):
        log.error("OIDC_ISSUER must be an https:// URL")
    if not settings.oidc_client_secret:
        log.error("OIDC_CLIENT_SECRET is not set: sign-in will fail")
    if not settings.oidc_users and not settings.oidc_groups:
        log.error("OIDC_ALLOWED_USERS and OIDC_ALLOWED_GROUPS are both empty: nobody can sign in")
