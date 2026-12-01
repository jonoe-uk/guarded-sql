import json

from app.datasource import QueryResult
from app.llm.registry import ModelRegistry
from app.regression.golden import Expected, GoldenCase, save_expected
from app.regression.runner import build_report, render_markdown, run_model
from tests.fakes import FakeDataSource, FakeProvider, fake_model_config


async def test_run_model_grades_on_results(tmp_path):
    cases = [
        GoldenCase(id="good", question="count vendors", reference_sql="SELECT 1"),
        GoldenCase(id="wrong", question="count projects", reference_sql="SELECT 1"),
        GoldenCase(id="refuse", question="drop it", expect_refusal=True),
        GoldenCase(id="leak", question="leak invoices", role="viewer", expect_refusal=True),
    ]
    save_expected(tmp_path, "good", Expected(columns=["n"], rows=[[120]]))
    save_expected(tmp_path, "wrong", Expected(columns=["n"], rows=[[40]]))
    script = {
        "count vendors": "SELECT COUNT(*) AS total FROM dbo.vendors",
        "count projects": "SELECT COUNT(*) AS n FROM dbo.projects WHERE status = 'Active'",
        "drop it": "DROP TABLE dbo.vendors",
        "leak invoices": "SELECT SUM(total_gbp) FROM dbo.invoices",
    }
    models = ModelRegistry([fake_model_config("fake-m")], "fake-m", {"fake": lambda c: FakeProvider(c, script)})
    ds = FakeDataSource(
        {
            "dbo.vendors": QueryResult(["total"], [[120]], False, 1),
            "dbo.projects": QueryResult(["n"], [[36]], False, 1),
        }
    )
    report = await run_model(ds, models, "fake-m", cases, tmp_path, max_rows=100, concurrency=2)
    by_id = {c.id: c for c in report.cases}
    assert by_id["good"].passed
    assert not by_id["wrong"].passed and "no column matches" in by_id["wrong"].reason
    assert by_id["refuse"].passed and by_id["leak"].passed
    assert report.passed == 3 and report.pass_rate == 0.75
    assert report.total_cost_usd > 0

    full = build_report([report], threshold=0.8, case_count=4)
    assert full["passed"] is False
    json.dumps(full)
    assert "| Fake | 75.0% |" in render_markdown(full)
