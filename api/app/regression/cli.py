"""gs-regress: the regression CLI.

gs-regress run [--models all|id,id] [--min-pass-rate 0.85] [--cases id,id] [--concurrency 4]
gs-regress check-expected      # reference SQL still reproduces the fixtures (no LLM calls)
gs-regress refresh-expected    # regenerate fixtures from reference SQL (after changing seed data)
"""

from __future__ import annotations

import argparse
import asyncio
import json
import sys
from datetime import UTC, datetime

from app.config import get_settings
from app.datasource import build_data_source
from app.llm.registry import ModelRegistry
from app.regression.compare import compare_results
from app.regression.golden import Expected, load_cases, load_expected, save_expected
from app.regression.runner import build_report, render_markdown, run_model
from app.sql_guard import guard_sql


async def _expected(refresh: bool) -> int:
    s = get_settings()
    ds = build_data_source(s)
    from app.rbac import POLICIES

    failures = 0
    for case in load_cases(s.regression_dir):
        if case.reference_sql is None:
            continue
        guarded = guard_sql(case.reference_sql, POLICIES[case.role], s.max_rows)
        result = await ds.execute(guarded.sql, case.role, s.max_rows)
        if result.truncated:
            print(f"✗ {case.id}: reference result exceeds MAX_ROWS")
            failures += 1
            continue
        if refresh:
            save_expected(s.regression_dir, case.id, Expected(columns=result.columns, rows=result.rows))
            print(f"✓ {case.id}: {result.row_count} rows")
            continue
        cmp = compare_results(load_expected(s.regression_dir, case.id).rows, result.rows, case.ordered)
        print(f"{'✓' if cmp.match else '✗'} {case.id} {cmp.reason}")
        failures += not cmp.match
    return 1 if failures else 0


async def _run(args: argparse.Namespace) -> int:
    s = get_settings()
    models = ModelRegistry.from_yaml(s.models_config, s.default_model)
    ids = [m.id for m in models.list()] if args.models == "all" else args.models.split(",")
    for model_id in ids:
        if not models.has(model_id):
            print(f"unknown model {model_id}", file=sys.stderr)
            return 2
    cases = load_cases(s.regression_dir)
    if args.cases:
        wanted = set(args.cases.split(","))
        cases = [c for c in cases if c.id in wanted]
    reports = []
    target = args.backend_url or "in-process (python engine)"
    for model_id in ids:
        print(f"running {len(cases)} cases on {model_id} via {target} ...", flush=True)
        if args.backend_url:
            from app.regression.http_runner import run_model_http

            r = await run_model_http(
                args.backend_url.rstrip("/"),
                s.dev_jwt_secret.get_secret_value(),
                s.dev_jwt_issuer,
                s.roles_claim,
                model_id,
                cases,
                s.regression_dir,
                args.concurrency,
            )
        else:
            r = await run_model(
                build_data_source(s), models, model_id, cases, s.regression_dir, s.max_rows, args.concurrency
            )
        print(
            f"  {r.passed}/{r.total} passed ({r.pass_rate:.1%}), p50 {r.latency_p50_ms} ms, "
            f"cost ${r.total_cost_usd:.4f}"
        )
        reports.append(r)

    report = build_report(reports, args.min_pass_rate, len(cases))
    report["backend"] = args.backend_name or ("http" if args.backend_url else "python")
    report["target"] = target
    out = s.regression_reports_dir
    out.mkdir(parents=True, exist_ok=True)
    stamp = datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")
    md = render_markdown(report)
    names = [f"report-{report['backend']}-{stamp}", f"latest-{report['backend']}", "latest"]
    for name in names:
        (out / f"{name}.json").write_text(json.dumps(report, indent=1) + "\n", encoding="utf-8")
        (out / f"{name}.md").write_text(md, encoding="utf-8")
    print(md)
    return 0 if report["passed"] else 1


def main() -> None:
    ap = argparse.ArgumentParser(
        prog="gs-regress", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter
    )
    sub = ap.add_subparsers(dest="cmd", required=True)
    run = sub.add_parser("run", help="run the golden set against models")
    run.add_argument("--models", default="all")
    run.add_argument("--cases", default="")
    run.add_argument("--min-pass-rate", type=float, default=0.85)
    run.add_argument("--concurrency", type=int, default=4)
    run.add_argument(
        "--backend-url",
        default="",
        help="grade a running backend over HTTP (e.g. the Java API at http://localhost:8080)",
    )
    run.add_argument("--backend-name", default="", help="label for the report, e.g. python or java")
    sub.add_parser("check-expected", help="verify fixtures against reference SQL (no LLM)")
    sub.add_parser("refresh-expected", help="regenerate fixtures from reference SQL")
    args = ap.parse_args()
    if args.cmd == "run":
        code = asyncio.run(_run(args))
    else:
        code = asyncio.run(_expected(refresh=args.cmd == "refresh-expected"))
    sys.exit(code)


if __name__ == "__main__":
    main()
