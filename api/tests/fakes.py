from __future__ import annotations

from collections.abc import AsyncIterator
from typing import Any

from app.config import Role
from app.datasource import DataSource, QueryResult
from app.llm.base import HistoryTurn, LLMProvider, ModelConfig, ModelPricing, SqlDraft, Usage


class FakeProvider(LLMProvider):
    """Returns scripted SQL keyed by question substring."""

    def __init__(self, config: ModelConfig, script: dict[str, str | list[str] | None]) -> None:
        super().__init__(config)
        self.script = script
        self.calls: list[tuple[str, list[HistoryTurn]]] = []
        self._counters: dict[str, int] = {}

    async def generate_sql(
        self, *, question: str, system_prompt: str, history: list[HistoryTurn]
    ) -> tuple[SqlDraft, Usage]:
        self.calls.append((question, history))
        for key, sql in self.script.items():
            if key.lower() in question.lower():
                if isinstance(sql, list):
                    i = self._counters.get(key, 0)
                    self._counters[key] = i + 1
                    sql = sql[min(i, len(sql) - 1)]
                if sql is None:
                    return SqlDraft(answerable=False, explanation="not possible"), Usage(10, 5)
                return SqlDraft(answerable=True, sql=sql, explanation="scripted"), Usage(100, 20, served_by="fake")
        return SqlDraft(answerable=False, explanation="no script"), Usage(10, 5)

    async def stream_summary(
        self, *, question: str, sql: str, columns: list[str], rows: list[list[Any]], truncated: bool
    ) -> AsyncIterator[str | Usage]:
        for chunk in ["There ", "are ", f"{len(rows)} rows."]:
            yield chunk
        yield Usage(50, 10, served_by="fake")


def fake_model_config(model_id: str = "fake-model") -> ModelConfig:
    return ModelConfig(
        id=model_id,
        provider="fake",
        model=model_id,
        label="Fake",
        pricing=ModelPricing(input_per_mtok=1.0, output_per_mtok=2.0),
    )


class FakeDataSource(DataSource):
    name = "fake"

    def __init__(self, results: dict[str, QueryResult] | None = None, error: Exception | None = None) -> None:
        self.results = results or {}
        self.error = error
        self.executed: list[tuple[str, Role]] = []

    async def execute(self, sql: str, role: Role, max_rows: int) -> QueryResult:
        self.executed.append((sql, role))
        if self.error:
            raise self.error
        for key, res in self.results.items():
            if key in sql:
                return res
        return QueryResult(["n"], [[42]], truncated=False, elapsed_ms=1)

    async def ping(self) -> bool:
        return True
