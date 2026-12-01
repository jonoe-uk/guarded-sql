"""Provision the jonoe̸ Query demo in Microsoft Fabric and load the synthetic data.

Steps (each idempotent; re-running skips what already exists):
  1. create (or find) the workspace and assign it to your Fabric capacity
  2. create a Lakehouse (staging for Parquet files) and a Warehouse (what the API queries)
  3. generate the synthetic dataset and upload it as Parquet to the Lakehouse Files area in OneLake
  4. create the tables in the Warehouse and load them with COPY INTO from OneLake
  5. apply roles, column grants and row-level security (data/sql/02_security.sql)
  6. map the three read-only service principals to the roles (fabric/sql/10_principals.sql)

Authentication: DefaultAzureCredential, i.e. `az login` locally, or a CI identity. The identity
running this script needs Admin on the workspace (it creates items and runs DDL). The API never
uses this identity; it uses the three read-only principals.

    pip install -e "api[data]"
    az login
    python fabric/setup_fabric.py --capacity-id <guid> --workspace "jonoe-query-demo" \
        --viewer-sp jq-viewer --analyst-sp jq-analyst --admin-sp jq-admin

Then set FABRIC_SQL_ENDPOINT / FABRIC_DATABASE from the script's output (see fabric/README.md).
"""

from __future__ import annotations

import argparse
import re
import struct
import sys
import time
from pathlib import Path
from typing import Any

import httpx
import pyodbc
from azure.identity import DefaultAzureCredential

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "data"))
from generate import TABLE_ORDER, generate, write_parquet  # noqa: E402

FABRIC_API = "https://api.fabric.microsoft.com/v1"
ONELAKE = "https://onelake.dfs.fabric.microsoft.com"
SCOPE_FABRIC = "https://api.fabric.microsoft.com/.default"
SCOPE_STORAGE = "https://storage.azure.com/.default"
SCOPE_SQL = "https://database.windows.net/.default"
SQL_COPT_SS_ACCESS_TOKEN = 1256


class Fabric:
    def __init__(self, cred: DefaultAzureCredential) -> None:
        self.cred = cred
        self.http = httpx.Client(timeout=60)

    def _h(self, scope: str = SCOPE_FABRIC) -> dict[str, str]:
        return {"Authorization": f"Bearer {self.cred.get_token(scope).token}"}

    def _wait(self, resp: httpx.Response) -> dict[str, Any]:
        """Handle Fabric's long-running-operation pattern (202 + Location)."""
        if resp.status_code == 202:
            loc = resp.headers["Location"]
            while True:
                time.sleep(int(resp.headers.get("Retry-After", "3")))
                resp = self.http.get(loc, headers=self._h())
                body = resp.json()
                if body.get("status") in ("Succeeded", "Failed"):
                    if body["status"] == "Failed":
                        raise RuntimeError(body)
                    result = self.http.get(f"{loc}/result", headers=self._h())
                    return result.json() if result.status_code == 200 else body
        resp.raise_for_status()
        return resp.json() if resp.content else {}

    def get(self, path: str) -> dict[str, Any]:
        r = self.http.get(f"{FABRIC_API}{path}", headers=self._h())
        r.raise_for_status()
        return r.json()  # type: ignore[no-any-return]

    def post(self, path: str, body: dict[str, Any]) -> dict[str, Any]:
        return self._wait(self.http.post(f"{FABRIC_API}{path}", headers=self._h(), json=body))

    def workspace(self, name: str, capacity_id: str) -> str:
        for ws in self.get("/workspaces")["value"]:
            if ws["displayName"] == name:
                print(f"workspace exists: {ws['id']}")
                return str(ws["id"])
        ws = self.post(
            "/workspaces",
            {"displayName": name, "capacityId": capacity_id, "description": "jonoe̸ Query public demo (synthetic data)"},
        )
        print(f"created workspace {ws['id']}")
        return str(ws["id"])

    def item(self, ws: str, kind: str, name: str) -> dict[str, Any]:
        collection = {"Lakehouse": "lakehouses", "Warehouse": "warehouses"}[kind]
        for it in self.get(f"/workspaces/{ws}/{collection}")["value"]:
            if it["displayName"] == name:
                print(f"{kind} exists: {it['id']}")
                return self.get(f"/workspaces/{ws}/{collection}/{it['id']}")
        created = self.post(f"/workspaces/{ws}/{collection}", {"displayName": name})
        print(f"created {kind} {created['id']}")
        for _ in range(40):  # wait for provisioning to finish and expose a SQL endpoint
            item = self.get(f"/workspaces/{ws}/{collection}/{created['id']}")
            if kind == "Lakehouse" or item.get("properties", {}).get("connectionString"):
                return item
            time.sleep(5)
        raise TimeoutError(f"{kind} {name} did not finish provisioning")

    def upload(self, ws: str, lakehouse: str, local: Path, remote: str) -> str:
        """Upload a file to OneLake (ADLS Gen2 DFS API: create, append, flush)."""
        url = f"{ONELAKE}/{ws}/{lakehouse}/Files/{remote}"
        h = self._h(SCOPE_STORAGE)
        data = local.read_bytes()
        self.http.put(url, params={"resource": "file", "overwrite": "true"}, headers=h).raise_for_status()
        self.http.patch(url, params={"action": "append", "position": 0}, headers=h, content=data).raise_for_status()
        self.http.patch(url, params={"action": "flush", "position": len(data)}, headers=h).raise_for_status()
        return url


def sql_connect(cred: DefaultAzureCredential, server: str, database: str) -> pyodbc.Connection:
    raw = cred.get_token(SCOPE_SQL).token.encode("utf-16-le")
    token = struct.pack(f"<I{len(raw)}s", len(raw), raw)
    conn_str = (
        f"DRIVER={{ODBC Driver 18 for SQL Server}};SERVER={server},1433;DATABASE={database};"
        "Encrypt=yes;TrustServerCertificate=no;"
    )
    return pyodbc.connect(conn_str, attrs_before={SQL_COPT_SS_ACCESS_TOKEN: token}, autocommit=True)


def run_sql_file(cur: pyodbc.Cursor, path: Path, variables: dict[str, str] | None = None) -> None:
    text = path.read_text(encoding="utf-8")
    for k, v in (variables or {}).items():
        if not re.fullmatch(r"[A-Za-z0-9 _.\-]+", v):
            raise ValueError(f"unsafe value for {k}")
        text = text.replace(f"$({k})", v)
    for batch in re.split(r"^\s*GO\s*$", text, flags=re.MULTILINE | re.IGNORECASE):
        if batch.strip():
            cur.execute(batch)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--capacity-id", required=True)
    ap.add_argument("--workspace", default="jonoe-query-demo")
    ap.add_argument("--lakehouse", default="jq_staging")
    ap.add_argument("--warehouse", default="jq_vendor_wh")
    ap.add_argument("--viewer-sp", required=True, help="Entra display name of the viewer principal")
    ap.add_argument("--analyst-sp", required=True)
    ap.add_argument("--admin-sp", required=True)
    args = ap.parse_args()

    cred = DefaultAzureCredential(exclude_interactive_browser_credential=False)
    fab = Fabric(cred)
    ws = fab.workspace(args.workspace, args.capacity_id)
    lh = fab.item(ws, "Lakehouse", args.lakehouse)
    wh = fab.item(ws, "Warehouse", args.warehouse)
    server = wh["properties"]["connectionString"]

    out = ROOT / "data" / "out"
    paths = write_parquet(generate(), out)
    urls = {p.stem: fab.upload(ws, lh["id"], p, f"jonoe_query/{p.name}") for p in paths}
    print(f"uploaded {len(urls)} Parquet files to OneLake")

    with sql_connect(cred, server, args.warehouse) as conn:
        cur = conn.cursor()
        run_sql_file(cur, ROOT / "data" / "sql" / "01_schema.sql")
        for table in TABLE_ORDER:
            cur.execute(f"COPY INTO dbo.{table} FROM '{urls[table]}' WITH (FILE_TYPE = 'PARQUET')")
            count = cur.execute(f"SELECT COUNT(*) FROM dbo.{table}").fetchone()[0]
            print(f"loaded {count:>5} rows into dbo.{table}")
        run_sql_file(cur, ROOT / "data" / "sql" / "02_security.sql")
        run_sql_file(
            cur,
            ROOT / "fabric" / "sql" / "10_principals.sql",
            {"VIEWER_SP": args.viewer_sp, "ANALYST_SP": args.analyst_sp, "ADMIN_SP": args.admin_sp},
        )

    print("\nDone. Configure the API with:")
    print(f"  DATA_SOURCE=fabric\n  FABRIC_SQL_ENDPOINT={server}\n  FABRIC_DATABASE={args.warehouse}")
    print("Then share the warehouse with each principal with *Read* only (not 'Read all data'); see fabric/README.md.")


if __name__ == "__main__":
    main()
