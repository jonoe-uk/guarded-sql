"""Runs against the seeded SQL Server container (docker compose / CI service)."""

import os

import pytest

from app.config import Settings
from app.datasource import DataSourceError
from app.datasource.local_sqlserver import LocalSqlServerSource
from app.rbac import POLICIES
from app.sql_guard import guard_sql

pytestmark = pytest.mark.integration

if not os.environ.get("LOCAL_ADMIN_PASSWORD"):
    pytest.skip("SQL Server not configured", allow_module_level=True)


@pytest.fixture(scope="module")
def ds():
    return LocalSqlServerSource(Settings(_env_file=None, auth_mode="dev", dev_jwt_secret="z" * 40))


async def test_guarded_query_runs(ds):
    g = guard_sql("SELECT region, COUNT(*) AS n FROM dbo.vendors GROUP BY region", POLICIES["viewer"], 50)
    res = await ds.execute(g.sql, "viewer", 50)
    assert sum(r[1] for r in res.rows) == 120


async def test_row_cap_and_truncation(ds):
    res = await ds.execute("SELECT TOP 20 vendor_name FROM dbo.vendors", "viewer", 10)
    assert res.row_count == 10 and res.truncated


async def test_warehouse_denies_viewer_even_without_guard(ds):
    with pytest.raises(DataSourceError, match="permission"):
        await ds.execute("SELECT COUNT(*) FROM dbo.invoices", "viewer", 10)


async def test_warehouse_column_security_for_analyst(ds):
    with pytest.raises(DataSourceError, match="permission"):
        await ds.execute("SELECT SUM(total_gbp) FROM dbo.invoices", "analyst", 10)
    ok = await ds.execute(guard_sql("SELECT COUNT(*) FROM dbo.invoices", POLICIES["analyst"], 10).sql, "analyst", 10)
    assert ok.rows[0][0] > 0


async def test_row_level_security_hides_confidential_projects(ds):
    admin = await ds.execute("SELECT COUNT(*) FROM dbo.projects", "admin", 10)
    viewer = await ds.execute("SELECT COUNT(*) FROM dbo.projects", "viewer", 10)
    conf = await ds.execute("SELECT COUNT(*) FROM dbo.projects WHERE is_confidential = 1", "admin", 10)
    assert viewer.rows[0][0] == admin.rows[0][0] - conf.rows[0][0]


async def test_read_only_login_cannot_write(ds):
    with pytest.raises(DataSourceError):
        await ds.execute("DELETE FROM dbo.vendors", "admin", 10)


async def test_query_timeout(ds):
    from app.datasource import QueryTimeoutError

    ds.timeout_seconds = 1
    with pytest.raises(QueryTimeoutError):
        await ds.execute("WAITFOR DELAY '00:00:03'; SELECT 1", "viewer", 10)
    ds.timeout_seconds = 15
