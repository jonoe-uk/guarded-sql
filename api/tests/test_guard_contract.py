"""The shared guard contract (contracts/guard-cases.json), also run by the Java API's tests."""

import json
from pathlib import Path

import pytest

from app.rbac import POLICIES
from app.sql_guard import SqlGuardError, guard_sql

DOC = json.loads((Path(__file__).resolve().parents[2] / "contracts" / "guard-cases.json").read_text())


@pytest.mark.parametrize("case", DOC["cases"], ids=lambda c: f"{c['role']}:{c['sql'][:60]}")
def test_guard_contract(case):
    policy = POLICIES[case["role"]]
    if case["expect"] == "ok":
        sql = guard_sql(case["sql"], policy, DOC["max_rows"]).sql
        for s in case.get("contains", []):
            assert s.lower() in sql.lower(), sql
        for s in case.get("excludes", []):
            assert s.lower() not in sql.lower(), sql
    else:
        with pytest.raises(SqlGuardError) as e:
            guard_sql(case["sql"], policy, DOC["max_rows"])
        assert e.value.code in case["expect"], e.value.message
