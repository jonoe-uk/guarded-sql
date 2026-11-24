import json

import httpx
import jwt

from app.regression.golden import Expected, GoldenCase, save_expected
from app.regression.http_runner import mint_token, parse_sse, run_model_http

SECRET = "s" * 40


def sse(*events):
    return "".join(f"event: {n}\ndata: {json.dumps(d)}\n\n" for n, d in events)


def handler(request: httpx.Request) -> httpx.Response:
    claims = jwt.decode(request.headers["authorization"][7:], SECRET, algorithms=["HS256"], audience="jonoe-query-api")
    if request.url.path == "/v1/models":
        return httpx.Response(200, json=[{"id": "m1", "label": "Model One", "default": True}])
    q = json.loads(request.content)["question"]
    role = claims["roles"][0]
    if "vendors" in q:
        body = sse(
            ("meta", {}),
            ("sql", {"sql": "SELECT 1", "attempts": 1}),
            ("rows", {"columns": ["n"], "rows": [[120]]}),
            ("done", {"latency_ms": 5, "cost_usd": 0.001}),
        )
    elif role == "viewer":
        body = sse(("meta", {}), ("error", {"code": "table_not_permitted", "message": "no"}), ("done", {}))
    else:
        body = sse(("meta", {}), ("rows", {"columns": ["n"], "rows": [[1]]}), ("done", {}))
    return httpx.Response(200, text=body, headers={"content-type": "text/event-stream"})


def test_parse_sse_handles_both_backends_framing():
    py = 'event: meta\ndata: {"a": 1}\n\n'
    java = 'event:meta\ndata:{"a":1}\n\n'
    assert parse_sse(py) == parse_sse(java) == [("meta", {"a": 1})]


async def test_http_runner_grades_over_the_api(tmp_path):
    save_expected(tmp_path, "c1", Expected(columns=["n"], rows=[[120]]))
    cases = [
        GoldenCase(id="c1", question="how many vendors", reference_sql="SELECT 1"),
        GoldenCase(id="c2", question="invoice totals", role="viewer", expect_refusal=True),
        GoldenCase(id="c3", question="leak", expect_refusal=True),
    ]
    report = await run_model_http(
        "http://backend",
        SECRET,
        "jonoe-query-dev",
        "roles",
        "m1",
        cases,
        tmp_path,
        2,
        transport=httpx.MockTransport(handler),
    )
    by = {c.id: c for c in report.cases}
    assert report.label == "Model One"
    assert by["c1"].passed and by["c1"].cost_usd == 0.001
    assert by["c2"].passed and by["c2"].error_code == "table_not_permitted"
    assert not by["c3"].passed
    assert report.passed == 2


def test_minted_token_shape():
    claims = jwt.decode(
        mint_token(SECRET, "iss", "roles", "analyst", "sub"), SECRET, algorithms=["HS256"], audience="jonoe-query-api"
    )
    assert claims["roles"] == ["analyst"] and claims["iss"] == "iss"
