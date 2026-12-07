"""SQL Server container standing in for Fabric locally and in CI (same T-SQL dialect)."""

from __future__ import annotations

import pyodbc

from app.config import Role, Settings
from app.datasource.base import PyOdbcSource

LOGINS: dict[Role, str] = {"viewer": "gs_viewer", "analyst": "gs_analyst", "admin": "gs_admin"}


class LocalSqlServerSource(PyOdbcSource):
    name = "local-sqlserver"

    def __init__(self, settings: Settings) -> None:
        super().__init__(settings.query_timeout_seconds)
        self._s = settings
        self._passwords = {
            "viewer": settings.local_viewer_password,
            "analyst": settings.local_analyst_password,
            "admin": settings.local_admin_password,
        }

    def _connect(self, role: Role) -> pyodbc.Connection:
        s = self._s
        conn_str = (
            "DRIVER={ODBC Driver 18 for SQL Server};"
            f"SERVER={s.mssql_host},{s.mssql_port};DATABASE={s.mssql_database};"
            f"UID={LOGINS[role]};PWD={self._passwords[role].get_secret_value()};"
            "Encrypt=yes;TrustServerCertificate=yes;ApplicationIntent=ReadOnly;"
        )
        return pyodbc.connect(conn_str, timeout=5, readonly=True)
