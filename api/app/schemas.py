"""Request/response models. Pydantic validates every inbound field."""

from __future__ import annotations

import uuid
from typing import Any

from pydantic import BaseModel, ConfigDict, Field, field_validator


class ChatRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    question: str = Field(min_length=2, max_length=1000)
    conversation_id: uuid.UUID | None = None
    model: str | None = Field(default=None, pattern=r"^[a-z0-9][a-z0-9.\-]{1,63}$")

    @field_validator("question")
    @classmethod
    def _clean(cls, v: str) -> str:
        v = "".join(ch for ch in v if ch.isprintable() or ch in "\n\t").strip()
        if len(v) < 2:
            raise ValueError("question is empty")
        return v


class ModelOut(BaseModel):
    id: str
    label: str
    description: str
    effort: str
    default: bool


class MeOut(BaseModel):
    subject: str
    email: str | None
    role: str
    tables: dict[str, list[str]]
    can_view_admin: bool


class TurnOut(BaseModel):
    question: str
    sql: str | None
    answer: str
    columns: list[str]
    rows: list[list[Any]]
    truncated: bool
    error: str | None
    created_at: float


class ConversationSummary(BaseModel):
    id: str
    title: str
    model: str
    updated_at: float
    expires_at: float
    turns: int


class ConversationOut(ConversationSummary):
    history: list[TurnOut]
