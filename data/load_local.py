"""Create and seed the local SQL Server database that stands in for Fabric.

Reads connection settings from environment variables (see .env.example):
    MSSQL_HOST, MSSQL_PORT, MSSQL_SA_PASSWORD, MSSQL_DATABASE,
    LOCAL_VIEWER_PASSWORD, LOCAL_ANALYST_PASSWORD, LOCAL_ADMIN_PASSWORD

    python data/load_local.py            # idempotent: drops and recreates the tables
"""

from __future__ import annotations

import os
import re
import sys
import time
from pathlib import Path

import pyodbc

sys.path.insert(0, str(Path(__file__).parent))
from generate import SEED, TABLE_ORDER, generate

SQL_DIR = Path(__file__).parent / "sql"


def _conn_str(database: str) -> str:
    host = os.environ.get("MSSQL_HOST", "localhost")
    port = os.environ.get("MSSQL_PORT", "1433")
    pwd = os.environ["MSSQL_SA_PASSWORD"]
    return (
        "DRIVER={ODBC Driver 18 for SQL Server};"
        f"SERVER={host},{port};DATABASE={database};UID=sa;PWD={pwd};"
        "Encrypt=yes;TrustServerCertificate=yes;"
    )


def connect(database: str, attempts: int = 30) -> pyodbc.Connection:
    last: Exception | None = None
    for _ in range(attempts):
        try:
            return pyodbc.connect(_conn_str(database), autocommit=True, timeout=5)
        except pyodbc.Error as e:  # server still starting
            last = e
            time.sleep(2)
    raise RuntimeError(f"could not connect to SQL Server: {last}")


def run_script(
    cur: pyodbc.Cursor, path: Path, variables: dict[str, str] | None = None
) -> None:
    text = path.read_text(encoding="utf-8")
    for key, value in (variables or {}).items():
        if "'" in value:
            raise ValueError(f"{key} must not contain quotes")
        text = text.replace(f"$({key})", value)
    for batch in re.split(r"^\s*GO\s*$", text, flags=re.MULTILINE | re.IGNORECASE):
        if batch.strip():
            cur.execute(batch)


def main() -> None:
    db = os.environ.get("MSSQL_DATABASE", "jonoe_query")
    if not re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", db):
        raise ValueError("invalid database name")

    with connect("master") as conn:
        conn.cursor().execute(f"IF DB_ID('{db}') IS NULL CREATE DATABASE [{db}]")

    ds = generate(int(os.environ.get("SEED", SEED)))
    with connect(db) as conn:
        cur = conn.cursor()
        run_script(cur, SQL_DIR / "01_schema.sql")
        for table in TABLE_ORDER:
            rows = ds.tables[table]
            cols = list(rows[0])
            sql = f"INSERT INTO dbo.{table} ({', '.join(cols)}) VALUES ({', '.join('?' * len(cols))})"
            cur.fast_executemany = True
            cur.executemany(sql, [tuple(r[c] for c in cols) for r in rows])
            print(f"loaded {len(rows):>5} rows into dbo.{table}")
        run_script(cur, SQL_DIR / "02_security.sql")
        run_script(
            cur,
            SQL_DIR / "03_local_logins.sql",
            {
                "VIEWER_PASSWORD": os.environ["LOCAL_VIEWER_PASSWORD"],
                "ANALYST_PASSWORD": os.environ["LOCAL_ANALYST_PASSWORD"],
                "ADMIN_PASSWORD": os.environ["LOCAL_ADMIN_PASSWORD"],
            },
        )
    print("seed complete")


if __name__ == "__main__":
    main()
