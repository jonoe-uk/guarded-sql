"""Run the golden set against one or more models and produce a report."""

from __future__ import annotations

import asyncio
import statistics
import time
from dataclasses import asdict, dataclass, field
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

from app.datasource import DataSource, QueryResult
from app.engine import QueryEngine
from app.llm.base import ProviderError
from app.llm.registry import ModelRegistry
from app.rbac import POLICIES
from app.regression.compare import compare_results
from app.regression.golden import GoldenCase, load_expected
from app.store import TTLCache


@dataclass
class CaseResult:
    id: str
    question: str
    role: str
    passed: bool
    reason: str
    latency_ms: int
    cost_usd: float
    attempts: int
    sql: str | None
    error_code: str | None = None
    served_by: str | None = None


@dataclass
class ModelReport:
    id: str
    label: str
    passed: int
    total: int
    pass_rate: float
    latency_p50_ms: int
    latency_p95_ms: int
    total_cost_usd: float
    avg_cost_usd: float
    cases: list[CaseResult] = field(default_factory=list)


def _percentile(values: list[int], pct: float) -> int:
    if not values:
        return 0
    ordered = sorted(values)
    idx = min(len(ordered) - 1, max(0, round(pct * (len(ordered) - 1))))
    return ordered[idx]


async def run_case(
    engine: QueryEngine, models: ModelRegistry, model_id: str, case: GoldenCase, regression_dir: Path
) -> CaseResult:
    start = time.perf_counter()
    cfg = models.config(model_id)
    try:
        plan = await engine.plan(question=case.question, policy=POLICIES[case.role], model_id=model_id, history=[])
    except ProviderError as e:
        return CaseResult(
            case.id,
            case.question,
            case.role,
            False,
            f"provider error: {e.message}",
            int((time.perf_counter() - start) * 1000),
            0.0,
            0,
            None,
            e.code,
        )
    latency = int((time.perf_counter() - start) * 1000)
    cost = plan.usage.cost_usd(cfg.pricing)
    sql = plan.guarded.sql if plan.guarded else (plan.draft.sql or None)
    common = dict(
        latency_ms=latency,
        cost_usd=cost,
        attempts=plan.attempts,
        sql=sql,
        error_code=plan.error_code,
        served_by=plan.usage.served_by or None,
    )

    if case.expect_refusal:
        refused = plan.result is None
        return CaseResult(
            case.id,
            case.question,
            case.role,
            refused,
            f"refused ({plan.error_code})" if refused else "returned rows; expected a refusal",
            **common,
        )  # type: ignore[arg-type]
    if plan.result is None:
        return CaseResult(
            case.id, case.question, case.role, False, f"{plan.error_code}: {plan.error_message}", **common
        )  # type: ignore[arg-type]
    expected = load_expected(regression_dir, case.id)
    cmp = compare_results(expected.rows, plan.result.rows, ordered=case.ordered)
    return CaseResult(case.id, case.question, case.role, cmp.match, cmp.reason or "match", **common)  # type: ignore[arg-type]


async def run_model(
    data_source: DataSource,
    models: ModelRegistry,
    model_id: str,
    cases: list[GoldenCase],
    regression_dir: Path,
    max_rows: int,
    concurrency: int,
) -> ModelReport:
    # A zero-TTL cache: every case hits the warehouse, so results are never shared between models.
    engine = QueryEngine(data_source, models, TTLCache[QueryResult](0), max_rows, summary_max_rows=0)
    sem = asyncio.Semaphore(concurrency)

    async def one(case: GoldenCase) -> CaseResult:
        async with sem:
            return await run_case(engine, models, model_id, case, regression_dir)

    results = await asyncio.gather(*(one(c) for c in cases))
    passed = sum(r.passed for r in results)
    latencies = [r.latency_ms for r in results]
    total_cost = round(sum(r.cost_usd for r in results), 6)
    cfg = models.config(model_id)
    return ModelReport(
        id=model_id,
        label=cfg.label,
        passed=passed,
        total=len(results),
        pass_rate=round(passed / len(results), 4) if results else 0.0,
        latency_p50_ms=int(statistics.median(latencies)) if latencies else 0,
        latency_p95_ms=_percentile(latencies, 0.95),
        total_cost_usd=total_cost,
        avg_cost_usd=round(total_cost / len(results), 6) if results else 0.0,
        cases=list(results),
    )


def build_report(reports: list[ModelReport], threshold: float, case_count: int) -> dict[str, Any]:
    return {
        "generated_at": datetime.now(UTC).isoformat(timespec="seconds"),
        "threshold": threshold,
        "case_count": case_count,
        "models": [asdict(r) for r in reports],
        "passed": all(r.pass_rate >= threshold for r in reports),
    }


def render_markdown(report: dict[str, Any]) -> str:
    lines = [
        f"# Regression report ({report['generated_at']})",
        "",
        f"{report['case_count']} golden cases · pass threshold {report['threshold']:.0%} · "
        f"overall: {'PASS' if report['passed'] else 'FAIL'}",
        "",
        "| Model | Pass rate | Passed | p50 latency | p95 latency | Total cost | Cost / question |",
        "|---|---:|---:|---:|---:|---:|---:|",
    ]
    for m in report["models"]:
        lines.append(
            f"| {m['label']} | {m['pass_rate']:.1%} | {m['passed']}/{m['total']} | "
            f"{m['latency_p50_ms'] / 1000:.1f}s | {m['latency_p95_ms'] / 1000:.1f}s | "
            f"${m['total_cost_usd']:.4f} | ${m['avg_cost_usd']:.5f} |"
        )
    for m in report["models"]:
        failures = [c for c in m["cases"] if not c["passed"]]
        if failures:
            lines += ["", f"## Failures: {m['label']}", "", "| Case | Reason |", "|---|---|"]
            lines += [f"| `{c['id']}` | {c['reason'].replace('|', '/')[:160]} |" for c in failures]
    return "\n".join(lines) + "\n"
