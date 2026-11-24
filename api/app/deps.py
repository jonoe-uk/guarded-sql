"""Application container wired at startup and exposed to routes through app.state."""

from __future__ import annotations

from dataclasses import dataclass

from fastapi import Request

from app.audit import AuditLog
from app.config import Settings
from app.datasource import DataSource, QueryResult
from app.engine import ChatService, QueryEngine
from app.llm.registry import ModelRegistry
from app.ratelimit import RateLimiter
from app.store import ConversationStore, TTLCache


@dataclass
class Container:
    settings: Settings
    data_source: DataSource
    models: ModelRegistry
    conversations: ConversationStore
    results: TTLCache[QueryResult]
    audit: AuditLog
    limiter: RateLimiter
    engine: QueryEngine
    chat: ChatService


def build_container(
    settings: Settings, data_source: DataSource, models: ModelRegistry, audit: AuditLog | None = None
) -> Container:
    conversations = ConversationStore(settings.conversation_ttl_seconds)
    results: TTLCache[QueryResult] = TTLCache(settings.result_cache_ttl_seconds, max_items=2000)
    audit = audit or AuditLog(settings.audit_db_path)
    engine = QueryEngine(data_source, models, results, settings.max_rows, settings.summary_max_rows)
    return Container(
        settings=settings,
        data_source=data_source,
        models=models,
        conversations=conversations,
        results=results,
        audit=audit,
        limiter=RateLimiter(settings.rate_limit_per_minute, settings.rate_limit_burst),
        engine=engine,
        chat=ChatService(engine, conversations, audit),
    )


def get_container(request: Request) -> Container:
    container: Container = request.app.state.container
    return container
