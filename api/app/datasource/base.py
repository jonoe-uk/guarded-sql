"""DataSource interface: the only way the API touches the warehouse."""

from __future__ import annotations

import abc
import asyncio
import datetime as dt
import time
from dataclasses import dataclass
from decimal import Decimal
from typing import Any

import pyodbc

from app.config import Role

Cell = str | int | float | bool | None


@dataclass
class QueryResult:
    columns: list[str]
    rows: list[list[Cell]]
    truncated: bool
    elapsed_ms: int

    @property
    def row_count(self) -> int:
        return len(self.rows)


class DataSourceError(RuntimeError):
    pass


class QueryTimeoutError(DataSourceError):
    pass


def to_jsonable(value: Any) -> Cell:
    if value is None or isinstance(value, bool | int | str):
        return value
    if isinstance(value, Decimal):
        return float(value)
    if isinstance(value, float):
        return value
    if isinstance(value, dt.datetime | dt.date | dt.time):
        return value.isoformat()
    if isinstance(value, bytes | bytearray):
        return value.hex()
    return str(value)


class DataSource(abc.ABC):
    name: str

    @abc.abstractmethod
    async def execute(self, sql: str, role: Role, max_rows: int) -> QueryResult: ...

    @abc.abstractmethod
    async def ping(self) -> bool: ...


class PyOdbcSource(DataSource):
    """Shared pyodbc execution; subclasses supply per-role connections."""

    def __init__(self, timeout_seconds: int) -> None:
        self.timeout_seconds = timeout_seconds

    @abc.abstractmethod
    def _connect(self, role: Role) -> pyodbc.Connection: ...

    def _execute_sync(self, sql: str, role: Role, max_rows: int) -> QueryResult:
        start = time.perf_counter()
        conn = self._connect(role)
        try:
            conn.timeout = self.timeout_seconds  # server-side query timeout (seconds)
            cur = conn.cursor()
            try:
                cur.execute(sql)
            except pyodbc.OperationalError as e:
                if "HYT00" in str(e) or "timeout" in str(e).lower():
                    raise QueryTimeoutError(f"query exceeded {self.timeout_seconds}s") from e
                raise DataSourceError(_safe_message(e)) from e
            except pyodbc.Error as e:
                raise DataSourceError(_safe_message(e)) from e
            columns = [d[0] for d in cur.description or []]
            fetched = cur.fetchmany(max_rows + 1)
            rows = [[to_jsonable(v) for v in r] for r in fetched[:max_rows]]
            return QueryResult(
                columns, rows, truncated=len(fetched) > max_rows, elapsed_ms=int((time.perf_counter() - start) * 1000)
            )
        finally:
            conn.close()

    async def execute(self, sql: str, role: Role, max_rows: int) -> QueryResult:
        return await asyncio.to_thread(self._execute_sync, sql, role, max_rows)

    async def ping(self) -> bool:
        def _ping() -> bool:
            conn = self._connect("viewer")
            try:
                conn.cursor().execute("SELECT 1").fetchone()
                return True
            finally:
                conn.close()

        try:
            return await asyncio.to_thread(_ping)
        except Exception:
            return False


def _safe_message(e: pyodbc.Error) -> str:
    """Strip driver noise; keep the SQL Server message (no connection details)."""
    text = str(e.args[1] if len(e.args) > 1 else e)
    text = text.split("[SQL Server]")[-1]
    return text.split("(SQLExecDirectW)")[0].strip()[:300]
