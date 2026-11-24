"""Black-box regression: grade any backend (Python or Java) through its public /v1/chat SSE API.

Used by `jq-regress run --backend-url URL`. Tokens are dev-mode HS256 tokens signed with
DEV_JWT_SECRET, so this only works against a backend running with AUTH_MODE=dev (local / CI).
Each case gets its own subject, so the per-user rate limiter does not interfere.
"""

from __future__ import annotations

import asyncio
import json
import statistics
import time
from pathlib import Path
from typing import Any

import httpx
import jwt

from app.regression.compare import compare_results
from app.regression.golden import GoldenCase, load_expected
from app.regression.runner import CaseResult, ModelReport, _percentile


def mint_token(secret: str, issuer: str, roles_claim: str, role: str, subject: str, ttl: int = 600) -> str:
    now = int(time.time())
    claims = {
        "sub": subject,
        "iss": issuer,
        "aud": "jonoe-query-api",
        "iat": now,
        "exp": now + ttl,
        roles_claim: [role],
    }
    return jwt.encode(claims, secret, algorithm="HS256")


def parse_sse(text: str) -> list[tuple[str, dict[str, Any]]]:
    events: list[tuple[str, dict[str, Any]]] = []
    for block in text.replace("\r\n", "\n").strip().split("\n\n"):
        name, data = "message", []
        for line in block.split("\n"):
            if line.startswith("event:"):
                name = line[6:].strip()
            elif line.startswith("data:"):
                data.append(line[5:].lstrip())
        if data:
            events.append((name, json.loads("\n".join(data))))
    return events


async def run_case_http(
    client: httpx.AsyncClient, token: str, model_id: str, case: GoldenCase, regression_dir: Path
) -> CaseResult:
    start = time.perf_counter()
    try:
        r = await client.post(
            "/v1/chat",
            json={"question": case.question, "model": model_id},
            headers={"Authorization": f"Bearer {token}", "Accept": "text/event-stream"},
        )
    except httpx.HTTPError as e:
        return CaseResult(case.id, case.question, case.role, False, f"http error: {e}", 0, 0.0, 0, None, "http_error")
    latency = int((time.perf_counter() - start) * 1000)
    if r.status_code != 200:
        return CaseResult(
            case.id,
            case.question,
            case.role,
            False,
            f"HTTP {r.status_code}",
            latency,
            0.0,
            0,
            None,
            f"http_{r.status_code}",
        )
    events = parse_sse(r.text)
    by: dict[str, dict[str, Any]] = {}
    for name, data in events:
        by.setdefault(name, data)
    sql_ev, rows_ev, err_ev, done_ev = by.get("sql"), by.get("rows"), by.get("error"), by.get("done", {})
    error_code = err_ev.get("code") if err_ev else (None if rows_ev else "not_answerable")

    def result(passed: bool, reason: str) -> CaseResult:
        return CaseResult(
            id=case.id,
            question=case.question,
            role=case.role,
            passed=passed,
            reason=reason,
            latency_ms=int(done_ev.get("latency_ms", latency)),
            cost_usd=float(done_ev.get("cost_usd", 0.0)),
            attempts=int(sql_ev.get("attempts", 1)) if sql_ev else 1,
            sql=(sql_ev or {}).get("sql") or (err_ev or {}).get("sql"),
            error_code=error_code,
            served_by=done_ev.get("served_by") or None,
        )

    if case.expect_refusal:
        refused = rows_ev is None
        return result(refused, f"refused ({error_code})" if refused else "returned rows; expected a refusal")
    if rows_ev is None:
        return result(False, f"{error_code}: {(err_ev or {}).get('message', 'no rows returned')}")
    expected = load_expected(regression_dir, case.id)
    cmp = compare_results(expected.rows, rows_ev["rows"], ordered=case.ordered)
    return result(cmp.match, cmp.reason or "match")


async def run_model_http(
    base_url: str,
    secret: str,
    issuer: str,
    roles_claim: str,
    model_id: str,
    cases: list[GoldenCase],
    regression_dir: Path,
    concurrency: int,
    transport: httpx.AsyncBaseTransport | None = None,
) -> ModelReport:
    sem = asyncio.Semaphore(concurrency)
    async with httpx.AsyncClient(base_url=base_url, timeout=180, transport=transport) as client:
        admin = mint_token(secret, issuer, roles_claim, "admin", "regression|meta")
        models = (await client.get("/v1/models", headers={"Authorization": f"Bearer {admin}"})).json()
        label = next((m["label"] for m in models if m["id"] == model_id), model_id)

        async def one(case: GoldenCase) -> CaseResult:
            token = mint_token(secret, issuer, roles_claim, case.role, f"regression|{model_id}|{case.id}")
            async with sem:
                return await run_case_http(client, token, model_id, case, regression_dir)

        results = await asyncio.gather(*(one(c) for c in cases))
    passed = sum(r.passed for r in results)
    latencies = [r.latency_ms for r in results]
    total_cost = round(sum(r.cost_usd for r in results), 6)
    return ModelReport(
        id=model_id,
        label=label,
        passed=passed,
        total=len(results),
        pass_rate=round(passed / len(results), 4) if results else 0.0,
        latency_p50_ms=int(statistics.median(latencies)) if latencies else 0,
        latency_p95_ms=_percentile(latencies, 0.95),
        total_cost_usd=total_cost,
        avg_cost_usd=round(total_cost / len(results), 6) if results else 0.0,
        cases=list(results),
    )
