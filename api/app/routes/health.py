from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends
from fastapi.responses import JSONResponse

from app.deps import Container, get_container

router = APIRouter(tags=["health"])


@router.get("/health")
async def health() -> dict[str, str]:
    return {"status": "ok", "backend": "python"}


@router.get("/ready")
async def ready(c: Annotated[Container, Depends(get_container)]) -> JSONResponse:
    ok = await c.data_source.ping()
    return JSONResponse(
        {"status": "ok" if ok else "degraded", "data_source": c.data_source.name}, status_code=200 if ok else 503
    )
