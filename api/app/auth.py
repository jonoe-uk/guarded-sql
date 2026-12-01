"""Bearer-token authentication.

auth0 mode: RS256 access tokens from Auth0, verified against the tenant JWKS
            (issuer, audience, expiry, max age). Roles come from a namespaced claim
            added by an Auth0 post-login Action (see docs/auth0.md).
dev mode:   HS256 tokens minted by the BFF's local role picker. Refused in production.
"""

from __future__ import annotations

import time
from dataclasses import dataclass
from functools import lru_cache
from typing import Annotated, Any

import jwt
from fastapi import Depends, HTTPException, Request, status

from app.config import Role, Settings, get_settings
from app.observability import user_var
from app.rbac import POLICIES, RolePolicy, effective_role


@dataclass(frozen=True)
class Principal:
    subject: str
    role: Role
    email: str | None

    @property
    def policy(self) -> RolePolicy:
        return POLICIES[self.role]


@lru_cache(maxsize=4)
def _jwks_client(domain: str) -> jwt.PyJWKClient:
    return jwt.PyJWKClient(f"https://{domain}/.well-known/jwks.json", cache_keys=True, lifespan=3600)


def _unauthorized(detail: str) -> HTTPException:
    return HTTPException(status.HTTP_401_UNAUTHORIZED, detail=detail, headers={"WWW-Authenticate": "Bearer"})


def decode_token(token: str, settings: Settings) -> dict[str, Any]:
    options: Any = {"require": ["exp", "iat", "sub", "iss", "aud"]}
    try:
        if settings.auth_mode == "auth0":
            key = _jwks_client(settings.auth0_domain).get_signing_key_from_jwt(token).key
            claims = jwt.decode(
                token,
                key,
                algorithms=["RS256"],
                audience=settings.auth0_audience,
                issuer=f"https://{settings.auth0_domain}/",
                options=options,
                leeway=30,
            )
        else:
            claims = jwt.decode(
                token,
                settings.dev_jwt_secret.get_secret_value(),
                algorithms=["HS256"],
                audience="jonoe-query-api",
                issuer=settings.dev_jwt_issuer,
                options=options,
                leeway=5,
            )
    except jwt.ExpiredSignatureError as e:
        raise _unauthorized("token expired") from e
    except (jwt.InvalidTokenError, jwt.PyJWKClientError) as e:
        raise _unauthorized("invalid token") from e
    if time.time() - float(claims["iat"]) > settings.max_token_age_seconds + 30:
        raise _unauthorized("token too old")
    return claims


def principal_from_claims(claims: dict[str, Any], settings: Settings) -> Principal:
    raw_roles = claims.get(settings.roles_claim, [])
    roles = [r for r in raw_roles if isinstance(r, str)] if isinstance(raw_roles, list) else []
    role = effective_role(roles)
    if role is None:
        raise HTTPException(status.HTTP_403_FORBIDDEN, detail="no application role assigned")
    email = claims.get(f"{settings.roles_claim.rsplit('/', 1)[0]}/email") or claims.get("email")
    return Principal(subject=str(claims["sub"]), role=role, email=email if isinstance(email, str) else None)


async def get_principal(request: Request, settings: Annotated[Settings, Depends(get_settings)]) -> Principal:
    header = request.headers.get("authorization", "")
    scheme, _, token = header.partition(" ")
    if scheme.lower() != "bearer" or not token:
        raise _unauthorized("missing bearer token")
    principal = principal_from_claims(decode_token(token, settings), settings)
    user_var.set(principal.subject)
    request.state.principal = principal
    return principal


def require_admin(principal: Annotated[Principal, Depends(get_principal)]) -> Principal:
    if principal.role != "admin":
        raise HTTPException(status.HTTP_403_FORBIDDEN, detail="admin role required")
    return principal


CurrentPrincipal = Annotated[Principal, Depends(get_principal)]
AdminPrincipal = Annotated[Principal, Depends(require_admin)]
