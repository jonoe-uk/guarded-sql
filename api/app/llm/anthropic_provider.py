"""Claude models through the official Anthropic SDK."""

from __future__ import annotations

import json
from collections.abc import AsyncIterator
from typing import Any

import anthropic

from app.llm.base import HistoryTurn, LLMProvider, ModelConfig, ProviderError, SqlDraft, Usage
from app.llm.prompts import SQL_OUTPUT_SCHEMA, SUMMARY_SYSTEM_PROMPT, summary_user_message

FALLBACK_BETA = "server-side-fallback-2026-07-01"


def _usage(u: Any, served_by: str) -> Usage:
    return Usage(
        input_tokens=getattr(u, "input_tokens", 0) or 0,
        output_tokens=getattr(u, "output_tokens", 0) or 0,
        cache_read_tokens=getattr(u, "cache_read_input_tokens", 0) or 0,
        cache_write_tokens=getattr(u, "cache_creation_input_tokens", 0) or 0,
        served_by=served_by,
    )


class AnthropicProvider(LLMProvider):
    def __init__(self, config: ModelConfig, client: anthropic.AsyncAnthropic | None = None) -> None:
        super().__init__(config)
        # Reads ANTHROPIC_API_KEY from the environment. Retries 429/5xx twice by default.
        self.client = client or anthropic.AsyncAnthropic(timeout=60.0, max_retries=2)

    def _extra(self) -> dict[str, Any]:
        """On a safety-classifier refusal, let the API re-run on a fallback model in the same call."""
        if self.config.server_fallbacks:
            return {"betas": [FALLBACK_BETA], "fallbacks": "default"}
        return {}

    async def generate_sql(
        self, *, question: str, system_prompt: str, history: list[HistoryTurn]
    ) -> tuple[SqlDraft, Usage]:
        messages: list[dict[str, Any]] = []
        for turn in history[-6:]:
            messages.append({"role": "user", "content": turn.question})
            messages.append(
                {
                    "role": "assistant",
                    "content": json.dumps(
                        {"answerable": turn.sql is not None, "sql": turn.sql or "", "explanation": ""}
                    ),
                }
            )
        messages.append({"role": "user", "content": question})

        try:
            params: dict[str, Any] = {
                "model": self.config.model,
                "max_tokens": 16000,
                "system": [{"type": "text", "text": system_prompt, "cache_control": {"type": "ephemeral"}}],
                "messages": messages,
                "output_config": {
                    "effort": self.config.sql_effort,
                    "format": {"type": "json_schema", "schema": SQL_OUTPUT_SCHEMA},
                },
                **self._extra(),
            }
            response = await self.client.beta.messages.create(**params)
        except anthropic.RateLimitError as e:
            raise ProviderError("llm_rate_limited", "the model provider is rate limiting; retry shortly") from e
        except anthropic.APIStatusError as e:
            raise ProviderError("llm_error", f"model provider error ({e.status_code})") from e
        except anthropic.APIConnectionError as e:
            raise ProviderError("llm_unavailable", "could not reach the model provider") from e

        usage = _usage(response.usage, response.model)
        if response.stop_reason == "refusal":
            raise ProviderError("llm_refused", "the model declined this request")
        if response.stop_reason == "max_tokens":
            raise ProviderError("llm_truncated", "the model ran out of output tokens")
        text = "".join(b.text for b in response.content if b.type == "text")
        try:
            return SqlDraft.model_validate_json(text), usage
        except ValueError as e:
            raise ProviderError("llm_bad_output", "the model returned malformed output") from e

    async def stream_summary(
        self, *, question: str, sql: str, columns: list[str], rows: list[list[Any]], truncated: bool
    ) -> AsyncIterator[str | Usage]:
        content = summary_user_message(question, sql, columns, rows, truncated)
        try:
            params: dict[str, Any] = {
                "model": self.config.model,
                "max_tokens": 4000,
                "system": SUMMARY_SYSTEM_PROMPT,
                "messages": [{"role": "user", "content": content}],
                "output_config": {"effort": self.config.summary_effort},
                **self._extra(),
            }
            async with self.client.beta.messages.stream(**params) as stream:
                async for text in stream.text_stream:
                    yield text
                final = await stream.get_final_message()
        except anthropic.RateLimitError as e:
            raise ProviderError("llm_rate_limited", "the model provider is rate limiting; retry shortly") from e
        except anthropic.APIStatusError as e:
            raise ProviderError("llm_error", f"model provider error ({e.status_code})") from e
        except anthropic.APIConnectionError as e:
            raise ProviderError("llm_unavailable", "could not reach the model provider") from e
        if final.stop_reason == "refusal":
            yield "\n\n_(The model declined to summarise this result.)_"
        yield _usage(final.usage, final.model)
