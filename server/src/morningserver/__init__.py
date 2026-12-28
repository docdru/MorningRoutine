"""Morning Routine server: one place for the children's routines, days off and stars."""

import os

__version__ = "0.1.0"


def running_version() -> str:
    """The release this image was built from, or the package version."""
    return os.environ.get("MORNINGSERVER_VERSION") or __version__
