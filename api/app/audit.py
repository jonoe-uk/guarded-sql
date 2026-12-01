"""Append-only audit log of every question: who, which model, what SQL, what happened.

Stored in SQLite next to the API (the warehouse connection is read-only by design).
In Azure, mount a persistent volume or point AUDIT_DB_PATH at Azure Files.
"""

from __future__ import annotations

import asyncio
import sqlite3
import threading
import time
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any

SCHEMA = """
CREATE TABLE IF NOT EXISTS audit_log (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    ts            REAL    NOT NULL,
    request_id    TEXT    NOT NULL,
    user_sub      TEXT    NOT NULL,
    user_email    TEXT,
    role          TEXT    NOT NULL,
    model         TEXT    NOT NULL,
    served_by     TEXT,
    question      TEXT    NOT NULL,
    generated_sql TEXT,
    executed_sql  TEXT,
    outcome       TEXT    NOT NULL,
    error_code    TEXT,
    row_count     INTEGER,
    latency_ms    INTEGER,
    input_tokens  INTEGER,
    output_tokens INTEGER,
    cost_usd      REAL
);
CREATE INDEX IF NOT EXISTS ix_audit_ts ON audit_log(ts);
CREATE TRIGGER IF NOT EXISTS audit_no_update BEFORE UPDATE ON audit_log
BEGIN SELECT RAISE(ABORT, 'audit log is append-only'); END;
CREATE TRIGGER IF NOT EXISTS audit_no_delete BEFORE DELETE ON audit_log
BEGIN SELECT RAISE(ABORT, 'audit log is append-only'); END;
"""


@dataclass
class AuditEvent:
    request_id: str
    user_sub: str
    user_email: str | None
    role: str
    model: str
    question: str
    outcome: str  # answered | refused_guard | refused_model | error | rate_limited | cached
    served_by: str | None = None
    generated_sql: str | None = None
    executed_sql: str | None = None
    error_code: str | None = None
    row_count: int | None = None
    latency_ms: int | None = None
    input_tokens: int | None = None
    output_tokens: int | None = None
    cost_usd: float | None = None


class AuditLog:
    def __init__(self, path: Path) -> None:
        self.path = path
        if str(path) != ":memory:":
            path.parent.mkdir(parents=True, exist_ok=True)
        self._conn = sqlite3.connect(str(path), check_same_thread=False, isolation_level=None)
        self._conn.row_factory = sqlite3.Row
        self._conn.executescript(SCHEMA)
        self._lock = threading.Lock()

    def _write(self, event: AuditEvent) -> None:
        data = asdict(event)
        data["ts"] = time.time()
        cols = ", ".join(data)
        marks = ", ".join(f":{k}" for k in data)
        with self._lock:
            self._conn.execute(f"INSERT INTO audit_log ({cols}) VALUES ({marks})", data)

    async def record(self, event: AuditEvent) -> None:
        await asyncio.to_thread(self._write, event)

    def recent(self, limit: int = 100, offset: int = 0) -> list[dict[str, Any]]:
        with self._lock:
            cur = self._conn.execute("SELECT * FROM audit_log ORDER BY id DESC LIMIT ? OFFSET ?", (limit, offset))
            return [dict(r) for r in cur.fetchall()]

    def stats(self) -> dict[str, Any]:
        with self._lock:
            rows = self._conn.execute("SELECT outcome, COUNT(*) AS n FROM audit_log GROUP BY outcome").fetchall()
            return {r["outcome"]: r["n"] for r in rows}
