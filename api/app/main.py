"""FastAPI application factory."""

from __future__ import annotations

import asyncio
import contextlib
import logging
from collections.abc import AsyncIterator

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse

from app.config import Settings, get_settings
from app.datasource import build_data_source
from app.deps import Container, build_container
from app.llm.registry import ModelRegistry
from app.middleware import RequestContextMiddleware
from app.observability import configure_logging, request_id_var
from app.routes import admin, chat, health

log = logging.getLogger("jq.app")


async def _janitor(container: Container) -> None:
    """Purge expired conversations and cached results every minute."""
    while True:
        await asyncio.sleep(60)
        container.conversations._cache.purge_expired()
        container.results.purge_expired()


def create_app(settings: Settings | None = None, container: Container | None = None) -> FastAPI:
    settings = settings or get_settings()
    configure_logging(settings.log_level)

    @contextlib.asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        if getattr(app.state, "container", None) is None:
            models = ModelRegistry.from_yaml(settings.models_config, settings.default_model)
            app.state.container = build_container(settings, build_data_source(settings), models)
        task = asyncio.create_task(_janitor(app.state.container))
        log.info(
            "api started", extra={"data_source": app.state.container.data_source.name, "auth_mode": settings.auth_mode}
        )
        yield
        task.cancel()

    prod = settings.app_env == "production"
    app = FastAPI(
        title="jonoe̸ Query API",
        version="0.1.0",
        lifespan=lifespan,
        docs_url=None if prod else "/docs",
        redoc_url=None,
        openapi_url=None if prod else "/openapi.json",
    )
    app.state.container = container
    app.dependency_overrides[get_settings] = lambda: settings

    app.add_middleware(
        CORSMiddleware,
        allow_origins=settings.cors_origins,
        allow_credentials=False,
        allow_methods=["GET", "POST", "DELETE"],
        allow_headers=["Authorization", "Content-Type", "X-Request-ID"],
        expose_headers=["X-Request-ID", "Retry-After"],
        max_age=600,
    )
    app.add_middleware(RequestContextMiddleware, hsts=prod)

    @app.exception_handler(RequestValidationError)
    async def _validation(_: Request, exc: RequestValidationError) -> JSONResponse:
        # Do not echo the raw input back (it may be large or hostile).
        errors = [{"loc": e["loc"], "msg": e["msg"]} for e in exc.errors()]
        return JSONResponse({"detail": errors, "request_id": request_id_var.get()}, status_code=422)

    @app.exception_handler(Exception)
    async def _unhandled(_: Request, exc: Exception) -> JSONResponse:
        log.exception("unhandled error")
        return JSONResponse({"detail": "internal error", "request_id": request_id_var.get()}, status_code=500)

    app.include_router(health.router)
    app.include_router(chat.router)
    app.include_router(admin.router)
    return app
