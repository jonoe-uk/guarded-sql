"""NL -> SQL -> result -> summary pipeline, shared by the chat API and the regression suite."""

from __future__ import annotations

import logging
import time
from collections.abc import AsyncIterator
from dataclasses import dataclass, field
from typing import Any

from app.audit import AuditEvent, AuditLog
from app.auth import Principal
from app.datasource import DataSource, DataSourceError, QueryResult, QueryTimeoutError
from app.llm.base import HistoryTurn, ProviderError, SqlDraft, Usage
from app.llm.prompts import sql_system_prompt
from app.llm.registry import ModelRegistry
from app.observability import request_id_var
from app.rbac import RolePolicy
from app.sql_guard import GuardedSql, SqlGuardError, guard_sql
from app.store import Conversation, ConversationStore, TTLCache, Turn, result_cache_key

log = logging.getLogger("jq.engine")

# Errors worth one self-repair attempt: the model can plausibly fix these.
REPAIRABLE = {"parse_error", "unknown_column", "unknown_table", "db_error"}


@dataclass
class Plan:
    draft: SqlDraft
    guarded: GuardedSql | None
    result: QueryResult | None
    usage: Usage
    attempts: int
    error_code: str | None = None
    error_message: str | None = None
    cached: bool = False
    generated_sql: list[str] = field(default_factory=list)


class QueryEngine:
    def __init__(
        self,
        data_source: DataSource,
        models: ModelRegistry,
        results: TTLCache[QueryResult],
        max_rows: int,
        summary_max_rows: int,
    ) -> None:
        self.data_source = data_source
        self.models = models
        self.results = results
        self.max_rows = max_rows
        self.summary_max_rows = summary_max_rows

    async def _execute(self, guarded: GuardedSql, policy: RolePolicy) -> tuple[QueryResult, bool]:
        key = result_cache_key(policy.role, guarded.sql)
        cached = self.results.get(key)
        if cached is not None:
            return cached, True
        result = await self.data_source.execute(guarded.sql, policy.role, self.max_rows)
        self.results.set(key, result)
        return result, False

    async def plan(
        self, *, question: str, policy: RolePolicy, model_id: str, history: list[HistoryTurn], max_attempts: int = 2
    ) -> Plan:
        """Generate SQL, guard it and execute it, with one repair attempt on fixable errors."""
        provider = self.models.provider(model_id)
        system = sql_system_prompt(policy, self.max_rows)
        usage = Usage()
        turns = list(history)
        prompt = question
        generated: list[str] = []
        draft = SqlDraft(answerable=False)
        code: str | None = None
        message: str | None = None
        for attempt in range(1, max_attempts + 1):
            draft, u = await provider.generate_sql(question=prompt, system_prompt=system, history=turns)
            usage = usage + u
            if not draft.answerable or not draft.sql.strip():
                return Plan(
                    draft,
                    None,
                    None,
                    usage,
                    attempt,
                    "not_answerable",
                    draft.explanation or "this question can't be answered from the data you can access",
                    generated_sql=generated,
                )
            generated.append(draft.sql)
            try:
                guarded = guard_sql(draft.sql, policy, self.max_rows)
                result, cached = await self._execute(guarded, policy)
                return Plan(draft, guarded, result, usage, attempt, cached=cached, generated_sql=generated)
            except SqlGuardError as e:
                code, message = e.code, e.message
                guarded_or_none = None
            except QueryTimeoutError as e:
                return Plan(draft, None, None, usage, attempt, "query_timeout", str(e), generated_sql=generated)
            except DataSourceError as e:
                code, message = "db_error", str(e)
                guarded_or_none = guarded  # guard passed; the warehouse rejected it
            if code not in REPAIRABLE or attempt == max_attempts:
                return Plan(draft, guarded_or_none, None, usage, attempt, code, message, generated_sql=generated)
            log.info("repairing sql", extra={"error_code": code, "attempt": attempt})
            turns = [*turns, HistoryTurn(prompt, draft.sql)]
            prompt = f"That query failed: {message}. Return a corrected query for the original question: {question}"
        raise AssertionError("unreachable")


@dataclass
class ChatEvent:
    event: str
    data: dict[str, Any]


class ChatService:
    def __init__(self, engine: QueryEngine, conversations: ConversationStore, audit: AuditLog) -> None:
        self.engine = engine
        self.conversations = conversations
        self.audit = audit

    async def ask(
        self, *, principal: Principal, question: str, model_id: str, conversation: Conversation
    ) -> AsyncIterator[ChatEvent]:
        started = time.perf_counter()
        cfg = self.engine.models.config(model_id)
        request_id = request_id_var.get()
        yield ChatEvent(
            "meta",
            {
                "request_id": request_id,
                "conversation_id": conversation.id,
                "model": model_id,
                "model_label": cfg.label,
                "backend": "python",
                "role": principal.role,
            },
        )

        history = [HistoryTurn(t.question, t.sql) for t in conversation.turns if t.sql]
        audit = AuditEvent(
            request_id=request_id,
            user_sub=principal.subject,
            user_email=principal.email,
            role=principal.role,
            model=model_id,
            question=question,
            outcome="error",
        )
        turn = Turn(question=question, sql=None, answer="")
        usage = Usage()
        try:
            plan = await self.engine.plan(
                question=question, policy=principal.policy, model_id=model_id, history=history
            )
            usage = plan.usage
            audit.generated_sql = "\n-- retry --\n".join(plan.generated_sql) or None
            if plan.guarded is not None:
                audit.executed_sql = plan.guarded.sql
                yield ChatEvent(
                    "sql",
                    {
                        "sql": plan.guarded.sql,
                        "generated_sql": plan.draft.sql,
                        "explanation": plan.draft.explanation,
                        "attempts": plan.attempts,
                    },
                )
            if plan.error_code is not None:
                audit.outcome = (
                    "refused_model"
                    if plan.error_code == "not_answerable"
                    else ("error" if plan.error_code in ("db_error", "query_timeout") else "refused_guard")
                )
                audit.error_code = plan.error_code
                turn.error = plan.error_message
                turn.answer = plan.error_message or ""
                if plan.error_code == "not_answerable":
                    yield ChatEvent("token", {"text": turn.answer})
                else:
                    yield ChatEvent(
                        "error", {"code": plan.error_code, "message": plan.error_message, "sql": plan.draft.sql or None}
                    )
            else:
                assert plan.result is not None and plan.guarded is not None
                result = plan.result
                turn.sql = plan.guarded.sql
                turn.columns, turn.rows, turn.truncated = result.columns, result.rows, result.truncated
                audit.row_count = result.row_count
                audit.outcome = "cached" if plan.cached else "answered"
                yield ChatEvent(
                    "rows",
                    {
                        "columns": result.columns,
                        "rows": result.rows,
                        "row_count": result.row_count,
                        "truncated": result.truncated,
                        "elapsed_ms": result.elapsed_ms,
                        "cached": plan.cached,
                    },
                )
                provider = self.engine.models.provider(model_id)
                async for chunk in provider.stream_summary(
                    question=question,
                    sql=plan.guarded.sql,
                    columns=result.columns,
                    rows=result.rows[: self.engine.summary_max_rows],
                    truncated=result.truncated or result.row_count > self.engine.summary_max_rows,
                ):
                    if isinstance(chunk, Usage):
                        usage = usage + chunk
                    else:
                        turn.answer += chunk
                        yield ChatEvent("token", {"text": chunk})
        except ProviderError as e:
            audit.outcome, audit.error_code = "error", e.code
            turn.error = e.message
            yield ChatEvent("error", {"code": e.code, "message": e.message})
        except Exception:
            log.exception("chat pipeline failed")
            audit.outcome, audit.error_code = "error", "internal_error"
            turn.error = "internal error"
            yield ChatEvent("error", {"code": "internal_error", "message": "something went wrong"})
        finally:
            latency_ms = int((time.perf_counter() - started) * 1000)
            cost = usage.cost_usd(cfg.pricing)
            audit.served_by = usage.served_by or None
            audit.latency_ms = latency_ms
            audit.input_tokens = usage.input_tokens + usage.cache_read_tokens + usage.cache_write_tokens
            audit.output_tokens = usage.output_tokens
            audit.cost_usd = cost
            self.conversations.append(conversation, turn)
            await self.audit.record(audit)
            log.info(
                "question answered",
                extra={"outcome": audit.outcome, "model": model_id, "latency_ms": latency_ms, "cost_usd": cost},
            )
        yield ChatEvent(
            "done",
            {
                "latency_ms": latency_ms,
                "cost_usd": cost,
                "served_by": usage.served_by,
                "usage": {"input_tokens": audit.input_tokens, "output_tokens": usage.output_tokens},
            },
        )
