import time

import pytest
from fastapi import HTTPException

from app.auth import decode_token, principal_from_claims
from app.config import Settings


def test_valid_dev_token(settings, make_token):
    p = principal_from_claims(decode_token(make_token("analyst"), settings), settings)
    assert p.role == "analyst" and p.subject == "user-1"


def test_highest_role_wins(settings, make_token):
    p = principal_from_claims(decode_token(make_token(["viewer", "admin"]), settings), settings)
    assert p.role == "admin"


def test_no_role_forbidden(settings, make_token):
    with pytest.raises(HTTPException) as e:
        principal_from_claims(decode_token(make_token(["superuser"]), settings), settings)
    assert e.value.status_code == 403


@pytest.mark.parametrize(
    "overrides",
    [
        {"exp": int(time.time()) - 60},
        {"aud": "someone-else"},
        {"iss": "evil"},
        {"_secret": "x" * 40},
        {"iat": int(time.time()) - 3600, "exp": int(time.time()) + 600},
    ],
)
def test_rejected_tokens(settings, make_token, overrides):
    with pytest.raises(HTTPException) as e:
        decode_token(make_token("viewer", **overrides), settings)
    assert e.value.status_code == 401


def test_alg_none_rejected(settings):
    import jwt

    token = jwt.encode(
        {
            "sub": "x",
            "iss": settings.dev_jwt_issuer,
            "aud": "jonoe-query-api",
            "iat": int(time.time()),
            "exp": int(time.time()) + 60,
            settings.roles_claim: ["admin"],
        },
        key=None,
        algorithm="none",
    )
    with pytest.raises(HTTPException):
        decode_token(token, settings)


def test_dev_mode_forbidden_in_production():
    with pytest.raises(ValueError, match="not allowed"):
        Settings(_env_file=None, app_env="production", auth_mode="dev", dev_jwt_secret="y" * 40)


def test_short_dev_secret_rejected():
    with pytest.raises(ValueError, match="32"):
        Settings(_env_file=None, auth_mode="dev", dev_jwt_secret="short")
