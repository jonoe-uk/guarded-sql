"""Provider abstraction. A provider turns a question into SQL and streams a summary."""

from __future__ import annotations

import abc
from collections.abc import AsyncIterator
from dataclasses import dataclass
from typing import Any

from pydantic import BaseModel, Field


class ModelPricing(BaseModel):
    input_per_mtok: float
    output_per_mtok: float
    cache_read_per_mtok: float = 0.0


class ModelConfig(BaseModel):
    id: str = Field(pattern=r"^[a-z0-9][a-z0-9.\-]{1,63}$")
    provider: str
    model: str
    label: str
    description: str = ""
    sql_effort: str = "medium"
    summary_effort: str = "low"
    server_fallbacks: bool = False
    enabled: bool = True
    pricing: ModelPricing


@dataclass
class Usage:
    input_tokens: int = 0
    output_tokens: int = 0
    cache_read_tokens: int = 0
    cache_write_tokens: int = 0
    served_by: str = ""

    def __add__(self, other: Usage) -> Usage:
        return Usage(
            self.input_tokens + other.input_tokens,
            self.output_tokens + other.output_tokens,
            self.cache_read_tokens + other.cache_read_tokens,
            self.cache_write_tokens + other.cache_write_tokens,
            other.served_by or self.served_by,
        )

    def cost_usd(self, p: ModelPricing) -> float:
        # Cache writes bill at 1.25x input on the 5-minute TTL.
        return round(
            (
                self.input_tokens * p.input_per_mtok
                + self.cache_write_tokens * p.input_per_mtok * 1.25
                + self.cache_read_tokens * p.cache_read_per_mtok
                + self.output_tokens * p.output_per_mtok
            )
            / 1_000_000,
            6,
        )


class SqlDraft(BaseModel):
    answerable: bool
    sql: str = ""
    explanation: str = ""


@dataclass
class HistoryTurn:
    question: str
    sql: str | None


class ProviderError(RuntimeError):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code
        self.message = message


class LLMProvider(abc.ABC):
    def __init__(self, config: ModelConfig) -> None:
        self.config = config

    @abc.abstractmethod
    async def generate_sql(
        self, *, question: str, system_prompt: str, history: list[HistoryTurn]
    ) -> tuple[SqlDraft, Usage]: ...

    @abc.abstractmethod
    def stream_summary(
        self, *, question: str, sql: str, columns: list[str], rows: list[list[Any]], truncated: bool
    ) -> AsyncIterator[str | Usage]:
        """Yield text chunks, then exactly one Usage as the final item."""
