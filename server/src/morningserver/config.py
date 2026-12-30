"""Runtime configuration, read from environment variables (see deploy/.env.example)."""

from functools import lru_cache
from pathlib import Path
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from pydantic import field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="", extra="ignore")

    tz: str = "Europe/Zurich"
    data_dir: Path = Path("/data")
    public_url: str = "http://localhost:8080"
    # Directory with the built admin page (admin/dist). Served at "/" when it exists.
    admin_dist: Path | None = None

    # First-run admin account. Created only while no admin exists.
    admin_user: str = "admin"
    admin_password: str = ""
    session_days: int = 30

    # Single sign-on with OpenID Connect, e.g. Authelia. Setting OIDC_ISSUER turns it on and
    # the password login off. Everyone who may sign in is a full admin: an account listed in
    # OIDC_ALLOWED_USERS or a member of a group in OIDC_ALLOWED_GROUPS. Both empty = nobody.
    oidc_issuer: str = ""
    oidc_client_id: str = "morningroutine"
    oidc_client_secret: str = ""
    oidc_allowed_users: str = ""
    oidc_allowed_groups: str = ""
    oidc_label: str = "Authelia"

    @field_validator("tz")
    @classmethod
    def _known_zone(cls, tz: str) -> str:
        """A typo has to stop the server at the start, not break every request later."""
        try:
            ZoneInfo(tz)
        except (ZoneInfoNotFoundError, ValueError, OSError) as e:
            raise ValueError("TZ is not a known time zone, such as Europe/Zurich") from e
        return tz

    @property
    def oidc_enabled(self) -> bool:
        return bool(self.oidc_issuer.strip())

    @property
    def oidc_users(self) -> frozenset[str]:
        return _csv(self.oidc_allowed_users)

    @property
    def oidc_groups(self) -> frozenset[str]:
        return _csv(self.oidc_allowed_groups)

    @property
    def oidc_redirect_uri(self) -> str:
        return self.public_url.rstrip("/") + "/api/admin/oidc/callback"

    def oidc_allows(self, username: str, groups: frozenset[str] | set[str]) -> bool:
        return username in self.oidc_users or bool(self.oidc_groups & set(groups))

    @property
    def zone(self) -> ZoneInfo:
        return ZoneInfo(self.tz)

    @property
    def db_path(self) -> Path:
        return self.data_dir / "morningroutine.db"

    @property
    def secure_cookies(self) -> bool:
        return self.public_url.startswith("https://")


def _csv(value: str) -> frozenset[str]:
    return frozenset(part.strip() for part in value.split(",") if part.strip())


@lru_cache
def get_settings() -> Settings:
    return Settings()
