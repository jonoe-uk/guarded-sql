import json

import pytest
from fastapi.testclient import TestClient

from app.audit import AuditLog
from app.datasource import DataSourceError, QueryResult
from app.deps import build_container
from app.llm.registry import ModelRegistry
from app.main import create_app
from tests.fakes import FakeDataSource, FakeProvider, fake_model_config

SCRIPT = {
    "how many vendors": "SELECT COUNT(*) AS n FROM dbo.vendors",
    "total invoice value": "SELECT SUM(total_gbp) AS t FROM dbo.invoices",
    "drop": "DROP TABLE dbo.vendors",
    "impossible": None,
    "repair": ["SELECT nope FROM dbo.vendors", "SELECT COUNT(*) AS n FROM dbo.vendors"],
}


@pytest.fixture
def env(settings):
    providers: dict[str, FakeProvider] = {}

    def factory(cfg):
        providers[cfg.id] = FakeProvider(cfg, SCRIPT)
        return providers[cfg.id]

    models = ModelRegistry([fake_model_config("fake-a"), fake_model_config("fake-b")], "fake-a", {"fake": factory})
    ds = FakeDataSource({"COUNT(*)": QueryResult(["n"], [[120]], False, 3)})
    container = build_container(settings, ds, models, AuditLog(settings.audit_db_path))
    app = create_app(settings, container)
    with TestClient(app) as client:
        yield client, container, ds, providers


def auth(token):
    return {"Authorization": f"Bearer {token}"}


def sse(text: str) -> list[tuple[str, dict]]:
    events = []
    for block in text.strip().split("\n\n"):
        lines = dict(line.split(": ", 1) for line in block.splitlines())
        events.append((lines["event"], json.loads(lines["data"])))
    return events


def ask(client, token, question, **extra):
    r = client.post("/v1/chat", json={"question": question, **extra}, headers=auth(token))
    return r, sse(r.text) if r.status_code == 200 else []


def test_health_and_security_headers(env):
    client, *_ = env
    r = client.get("/health", headers={"X-Request-ID": "req-12345678"})
    assert r.status_code == 200
    assert r.headers["x-request-id"] == "req-12345678"
    assert r.headers["x-content-type-options"] == "nosniff"
    assert r.headers["x-frame-options"] == "DENY"
    assert "default-src 'none'" in r.headers["content-security-policy"]


def test_bad_request_id_replaced(env):
    client, *_ = env
    r = client.get("/health", headers={"X-Request-ID": "bad id\nwith newline"})
    assert r.headers["x-request-id"] != "bad id\nwith newline" and len(r.headers["x-request-id"]) == 32


def test_requires_auth(env):
    client, *_ = env
    assert client.get("/v1/me").status_code == 401
    assert client.post("/v1/chat", json={"question": "hi there"}).status_code == 401


def test_me(env, make_token):
    client, *_ = env
    body = client.get("/v1/me", headers=auth(make_token("analyst"))).json()
    assert body["role"] == "analyst"
    assert "amount_gbp" not in body["tables"]["invoices"]
    assert body["can_view_admin"] is False


def test_models(env, make_token):
    client, *_ = env
    body = client.get("/v1/models", headers=auth(make_token())).json()
    assert [m["id"] for m in body] == ["fake-a", "fake-b"] and body[0]["default"]
    assert all(m["effort"] in {"low", "medium", "high"} for m in body)


def test_chat_stream_happy_path(env, make_token):
    client, container, ds, _ = env
    r, events = ask(client, make_token("viewer"), "How many vendors are there?")
    assert r.status_code == 200 and r.headers["content-type"].startswith("text/event-stream")
    names = [e for e, _ in events]
    assert names[0] == "meta" and names[-1] == "done"
    assert events[0][1]["backend"] == "python" and r.headers["x-backend"] == "python"
    assert "sql" in names and "rows" in names and "token" in names
    sql = next(d for e, d in events if e == "sql")["sql"]
    assert sql.startswith("SELECT TOP")
    rows = next(d for e, d in events if e == "rows")
    assert rows["rows"] == [[120]]
    assert ds.executed[0][1] == "viewer"
    audit = container.audit.recent()
    assert audit[0]["outcome"] == "answered" and audit[0]["executed_sql"] == sql
    assert audit[0]["request_id"] == r.headers["x-request-id"]


def test_guard_blocks_forbidden_column_for_analyst(env, make_token):
    client, container, ds, _ = env
    _, events = ask(client, make_token("analyst"), "What is the total invoice value?")
    err = next(d for e, d in events if e == "error")
    assert err["code"] == "column_not_permitted"
    assert ds.executed == []
    assert container.audit.recent()[0]["outcome"] == "refused_guard"


def test_guard_blocks_ddl(env, make_token):
    client, _, ds, _ = env
    _, events = ask(client, make_token("admin"), "please drop everything")
    assert next(d for e, d in events if e == "error")["code"] == "forbidden_statement"
    assert ds.executed == []


def test_not_answerable(env, make_token):
    client, container, *_ = env
    _, events = ask(client, make_token("admin"), "something impossible")
    assert any(e == "token" for e, _ in events)
    assert container.audit.recent()[0]["outcome"] == "refused_model"


def test_repair_attempt(env, make_token):
    client, _, _ds, providers = env
    _, events = ask(client, make_token("admin"), "repair me")
    sql_ev = next(d for e, d in events if e == "sql")
    assert sql_ev["attempts"] == 2 and "COUNT(*)" in sql_ev["sql"]
    assert len(providers["fake-a"].calls) == 2


def test_db_error_surfaced(env, make_token, settings):
    client, _container, ds, _ = env
    ds.error = DataSourceError("The SELECT permission was denied")
    _, events = ask(client, make_token("admin"), "how many vendors")
    assert next(d for e, d in events if e == "error")["code"] == "db_error"


def test_result_cache_shared_within_role_only(env, make_token):
    client, _, ds, _ = env
    ask(client, make_token("viewer", sub="a"), "how many vendors")
    _, events = ask(client, make_token("viewer", sub="b"), "how many vendors")
    assert next(d for e, d in events if e == "rows")["cached"] is True
    _, events = ask(client, make_token("admin", sub="c"), "how many vendors")
    assert next(d for e, d in events if e == "rows")["cached"] is False
    assert len(ds.executed) == 2


def test_conversation_flow_and_privacy(env, make_token):
    client, _, _, providers = env
    alice = make_token("viewer", sub="alice")
    _, events = ask(client, alice, "how many vendors")
    conv_id = events[0][1]["conversation_id"]
    _, events = ask(client, alice, "how many vendors in UK", conversation_id=conv_id, model="fake-b")
    assert events[0][1]["conversation_id"] == conv_id and events[0][1]["model"] == "fake-b"
    assert providers["fake-b"].calls[0][1][0].question == "how many vendors"  # history passed

    lst = client.get("/v1/conversations", headers=auth(alice)).json()
    assert lst[0]["id"] == conv_id and lst[0]["turns"] == 2 and lst[0]["model"] == "fake-b"
    bob = make_token("viewer", sub="bob")
    assert client.get(f"/v1/conversations/{conv_id}", headers=auth(bob)).status_code == 404
    r, _ = ask(client, bob, "how many vendors", conversation_id=conv_id)
    assert r.status_code == 404
    assert client.delete(f"/v1/conversations/{conv_id}", headers=auth(alice)).status_code == 204
    assert client.get(f"/v1/conversations/{conv_id}", headers=auth(alice)).status_code == 404


def test_rate_limit(env, make_token):
    client, container, *_ = env
    token = make_token("viewer", sub="spammer")
    codes = [ask(client, token, "how many vendors")[0].status_code for _ in range(5)]
    assert codes[:3] == [200, 200, 200] and 429 in codes
    r = client.post("/v1/chat", json={"question": "how many vendors"}, headers=auth(token))
    assert r.status_code == 429 and int(r.headers["retry-after"]) >= 1
    assert container.audit.recent()[0]["outcome"] == "rate_limited"


@pytest.mark.parametrize(
    "body",
    [
        {"question": ""},
        {"question": "x" * 1001},
        {"question": "ok question", "model": "../../etc"},
        {"question": "ok question", "conversation_id": "not-a-uuid"},
        {"question": "ok question", "unexpected": 1},
    ],
)
def test_validation(env, make_token, body):
    client, *_ = env
    r = client.post("/v1/chat", json=body, headers=auth(make_token()))
    assert r.status_code == 422


def test_unknown_model(env, make_token):
    client, *_ = env
    r = client.post("/v1/chat", json={"question": "hello there", "model": "gpt-zero"}, headers=auth(make_token()))
    assert r.status_code == 422


def test_admin_endpoints(env, make_token, settings):
    client, *_ = env
    assert client.get("/v1/admin/audit", headers=auth(make_token("analyst"))).status_code == 403
    r = client.get("/v1/admin/audit", headers=auth(make_token("admin")))
    assert r.status_code == 200 and "items" in r.json()
    assert client.get("/v1/admin/regression", headers=auth(make_token("admin"))).status_code == 404
    reports = settings.regression_reports_dir
    reports.mkdir(parents=True)
    (reports / "latest.json").write_text('{"models": [], "passed": true}')
    assert client.get("/v1/admin/regression", headers=auth(make_token("admin"))).json()["passed"]


def test_audit_log_is_append_only(settings):
    import sqlite3

    from app.audit import AuditEvent

    log = AuditLog(settings.audit_db_path)
    log._write(AuditEvent("r1", "u", None, "viewer", "m", "q", "answered"))
    with pytest.raises(sqlite3.DatabaseError):
        log._conn.execute("DELETE FROM audit_log")
    with pytest.raises(sqlite3.DatabaseError):
        log._conn.execute("UPDATE audit_log SET outcome = 'x'")
