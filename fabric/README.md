# Microsoft Fabric setup

The API queries vendor data held in a **Fabric Warehouse** over T-SQL. Locally and in CI a SQL
Server 2022 container stands in for it: both sit behind the same `DataSource` interface
(`FabricWarehouseSource` and `LocalSqlServerSource`) and run the same DDL and security scripts.

> A Lakehouse **SQL analytics endpoint** works too: point `FABRIC_SQL_ENDPOINT` /
> `FABRIC_DATABASE` at it. The endpoint is read-only by nature and supports the same GRANT/RLS model.

## What gets created

| Item | Purpose |
|---|---|
| Workspace `jonoe-query-demo` | Holds everything, assigned to your F-SKU capacity |
| Lakehouse `jq_staging` | Landing zone: the synthetic Parquet files under `Files/jonoe_query/` |
| Warehouse `jq_vendor_wh` | The five tables the API queries, plus roles, column grants and RLS |
| 3 Entra ID identities | `jq-viewer`, `jq-analyst`, `jq-admin`: read-only, one per app role |

## 1. Prerequisites

- A Fabric capacity (F2 is plenty for the demo) and rights to create workspaces on it.
- Azure CLI (`az login`) as a user who will be workspace Admin.
- ODBC Driver 18 for SQL Server and `pip install -e "api[data]"`.
- Tenant setting **"Service principals can use Fabric APIs"** enabled for a security group that
  contains the three identities (Admin portal → Tenant settings → Developer settings).

## 2. Create the three read-only identities

Use **user-assigned managed identities** if the API runs on Azure Container Apps (no secrets at all),
or app registrations (service principals) otherwise:

```bash
for r in viewer analyst admin; do
  az identity create -g rg-jonoe-query -n jq-$r --query clientId -o tsv
done
```

Record each client ID: they become `FABRIC_VIEWER_CLIENT_ID`, `FABRIC_ANALYST_CLIENT_ID` and
`FABRIC_ADMIN_CLIENT_ID`. With managed identities, leave the `*_CLIENT_SECRET` variables empty and
the API uses `ManagedIdentityCredential`. With app registrations, put the client secrets in the host's
secret store (Container Apps secrets / Key Vault references), never in the repo.

## 3. Provision and load

```bash
python fabric/setup_fabric.py --capacity-id <capacity-guid> \
  --viewer-sp jq-viewer --analyst-sp jq-analyst --admin-sp jq-admin
```

The script creates the workspace, Lakehouse and Warehouse through the Fabric REST API, writes
the seeded dataset (`data/generate.py`) to Parquet, uploads it to OneLake, creates the tables
(`data/sql/01_schema.sql`), loads them with `COPY INTO` from OneLake, applies
`data/sql/02_security.sql` and maps the identities to roles (`fabric/sql/10_principals.sql`).
It is idempotent: re-running it rebuilds the tables from the same seed.

If you prefer Spark, `fabric/notebooks/load_from_lakehouse.py` does the load step from a Fabric notebook.

## 4. Share the warehouse (manual, one-off)

In the Warehouse, choose **Share** and add each of the three identities with **Read** only:
leave *"Read all data using SQL"* and *"Build reports"* **unchecked**. Do **not** give them a
workspace role. Workspace roles and ReadData imply `SELECT` on every object, which would bypass
the column grants and RLS below.

Verify by connecting as each identity and running `fabric/sql/20_verify.sql`.

## 5. Warehouse-side security (defence in depth)

The API's role allowlists (`api/app/rbac.py`) are the primary control. The warehouse repeats them,
so even a statement that somehow slipped past the SQL guard could not read more than the role allows:

| Role | Object/column security | Row-level security |
|---|---|---|
| `query_viewer` | `vendors`, `projects` only | confidential projects hidden |
| `query_analyst` | all tables; `invoices` without `amount_gbp`, `tax_gbp`, `total_gbp` | confidential projects hidden |
| `query_admin` | everything | sees all rows |

The identities hold `SELECT` only. No `INSERT`/`UPDATE`/`DELETE`/DDL is granted, and the API
also connects with `ApplicationIntent=ReadOnly` and a per-query timeout.

## 6. Point the API at Fabric

```bash
DATA_SOURCE=fabric
FABRIC_SQL_ENDPOINT=<xxxx>.datawarehouse.fabric.microsoft.com
FABRIC_DATABASE=jq_vendor_wh
FABRIC_TENANT_ID=<tenant-guid>
FABRIC_VIEWER_CLIENT_ID=...   FABRIC_ANALYST_CLIENT_ID=...   FABRIC_ADMIN_CLIENT_ID=...
```

`GET /ready` returns `{"data_source": "fabric-warehouse", "status": "ok"}` once the connection works.

## 7. Pause the capacity when the demo is idle

An F-SKU bills per second while it runs, and suspending it stops compute billing. (OneLake storage is
a few pence a month for this dataset.) While the capacity is paused, queries fail and `/ready` reports
`degraded`. The UI shows "The API is unavailable".

```bash
export AZ_SUBSCRIPTION_ID=... AZ_RESOURCE_GROUP=rg-jonoe-query FABRIC_CAPACITY_NAME=jqdemo
./fabric/capacity.sh status
./fabric/capacity.sh pause
./fabric/capacity.sh resume     # takes about a minute; then the demo works again
```

`.github/workflows/fabric-capacity.yml` pauses it every night at 22:17 UTC and exposes manual
pause/resume buttons (Actions → Fabric capacity → Run workflow). It signs in with GitHub OIDC
federation, so no Azure secret is stored in GitHub.
