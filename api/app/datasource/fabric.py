"""Microsoft Fabric Warehouse / Lakehouse SQL analytics endpoint over ODBC Driver 18.

Authentication is an Entra ID access token passed with SQL_COPT_SS_ACCESS_TOKEN, so no
password ever appears in a connection string. Each application role maps to its own
read-only identity (service principal or user-assigned managed identity), which lets the
warehouse's own GRANTs and row-level security apply per role.
"""

from __future__ import annotations

import struct
import threading
import time

import pyodbc
from azure.core.credentials import AccessToken, TokenCredential
from azure.identity import ClientSecretCredential, DefaultAzureCredential, ManagedIdentityCredential

from app.config import Role, Settings
from app.datasource.base import DataSourceError, PyOdbcSource

SQL_COPT_SS_ACCESS_TOKEN = 1256
FABRIC_SCOPE = "https://database.windows.net/.default"


def _token_struct(token: str) -> bytes:
    raw = token.encode("utf-16-le")
    return struct.pack(f"<I{len(raw)}s", len(raw), raw)


class FabricWarehouseSource(PyOdbcSource):
    name = "fabric-warehouse"

    def __init__(self, settings: Settings) -> None:
        super().__init__(settings.query_timeout_seconds)
        if not (settings.fabric_sql_endpoint and settings.fabric_database):
            raise DataSourceError("FABRIC_SQL_ENDPOINT and FABRIC_DATABASE are required")
        self._s = settings
        self._credentials: dict[Role, TokenCredential] = {
            role: self._credential_for(role) for role in ("viewer", "analyst", "admin")
        }
        self._tokens: dict[Role, AccessToken] = {}
        self._lock = threading.Lock()

    def _credential_for(self, role: Role) -> TokenCredential:
        s = self._s
        client_id: str = getattr(s, f"fabric_{role}_client_id")
        secret: str = getattr(s, f"fabric_{role}_client_secret").get_secret_value()
        if client_id and secret:
            return ClientSecretCredential(s.fabric_tenant_id, client_id, secret)
        if client_id:
            # User-assigned managed identity (Azure Container Apps) or workload identity.
            return ManagedIdentityCredential(client_id=client_id)
        return DefaultAzureCredential(exclude_interactive_browser_credential=True)

    def _token(self, role: Role) -> str:
        with self._lock:
            tok = self._tokens.get(role)
            if tok is None or tok.expires_on - time.time() < 300:
                tok = self._credentials[role].get_token(FABRIC_SCOPE)
                self._tokens[role] = tok
            return tok.token

    def _connect(self, role: Role) -> pyodbc.Connection:
        s = self._s
        conn_str = (
            "DRIVER={ODBC Driver 18 for SQL Server};"
            f"SERVER={s.fabric_sql_endpoint},1433;DATABASE={s.fabric_database};"
            "Encrypt=yes;TrustServerCertificate=no;ApplicationIntent=ReadOnly;"
        )
        return pyodbc.connect(
            conn_str,
            timeout=15,
            readonly=True,
            attrs_before={SQL_COPT_SS_ACCESS_TOKEN: _token_struct(self._token(role))},
        )
