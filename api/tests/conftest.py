from __future__ import annotations

import time
from collections.abc import Callable
from typing import Any

import jwt
import pytest

from app.config import Settings

SECRET = "test-secret-test-secret-test-secret-0123"


@pytest.fixture
def settings(tmp_path) -> Settings:
    return Settings(
        _env_file=None,  # type: ignore[call-arg]
        app_env="test",
        auth_mode="dev",
        dev_jwt_secret=SECRET,
        audit_db_path=tmp_path / "audit.db",
        rate_limit_per_minute=60,
        rate_limit_burst=3,
        regression_dir=tmp_path / "regression",
    )


@pytest.fixture
def make_token(settings: Settings) -> Callable[..., str]:
    def _make(role: str | list[str] = "viewer", sub: str = "user-1", **overrides: Any) -> str:
        now = int(time.time())
        claims: dict[str, Any] = {
            "sub": sub,
            "iss": settings.dev_jwt_issuer,
            "aud": "guarded-sql-api",
            "iat": now,
            "exp": now + 600,
            settings.roles_claim: role if isinstance(role, list) else [role],
        }
        claims.update(overrides)
        return jwt.encode(claims, overrides.pop("_secret", SECRET), algorithm="HS256")

    return _make
