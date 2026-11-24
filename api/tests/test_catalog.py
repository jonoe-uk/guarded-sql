import re
from pathlib import Path

from app.catalog import TABLES
from app.llm.prompts import schema_context, sql_system_prompt
from app.rbac import POLICIES

SCHEMA_SQL = Path(__file__).resolve().parents[2] / "data" / "sql" / "01_schema.sql"


def test_catalog_matches_ddl():
    ddl = SCHEMA_SQL.read_text()
    for name, table in TABLES.items():
        block = re.search(rf"CREATE TABLE dbo\.{name} \((.*?)\n\);", ddl, re.S)
        assert block, name
        cols = [line.split()[0] for line in block.group(1).strip().splitlines()]
        assert cols == table.column_names(), name


def test_prompt_only_contains_permitted_schema():
    viewer = schema_context(POLICIES["viewer"])
    assert "dbo.vendors" in viewer and "invoices" not in viewer and "purchase_orders" not in viewer
    analyst = schema_context(POLICIES["analyst"])
    assert "dbo.invoices" in analyst and " amount_gbp " not in analyst and " total_gbp " not in analyst
    assert " total_gbp " in schema_context(POLICIES["admin"])


def test_prompt_mentions_injection_rule():
    assert "untrusted" in sql_system_prompt(POLICIES["viewer"], 100)
