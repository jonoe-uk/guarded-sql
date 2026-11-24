from __future__ import annotations

import json
from typing import Annotated, Any

from fastapi import APIRouter, Depends, HTTPException, Query

from app.auth import AdminPrincipal
from app.deps import Container, get_container

router = APIRouter(prefix="/v1/admin", tags=["admin"])
ContainerDep = Annotated[Container, Depends(get_container)]


@router.get("/audit")
async def audit(
    _: AdminPrincipal,
    c: ContainerDep,
    limit: Annotated[int, Query(ge=1, le=500)] = 100,
    offset: Annotated[int, Query(ge=0, le=100_000)] = 0,
) -> dict[str, Any]:
    return {"items": c.audit.recent(limit, offset), "stats": c.audit.stats()}


@router.get("/regression")
async def regression(_: AdminPrincipal, c: ContainerDep) -> dict[str, Any]:
    reports = c.settings.regression_reports_dir
    path = reports / "latest-python.json"
    if not path.exists():
        path = reports / "latest.json"
    if not path.exists():
        raise HTTPException(404, detail="no regression report yet; run `jq-regress`")
    data: dict[str, Any] = json.loads(path.read_text(encoding="utf-8"))
    return data
