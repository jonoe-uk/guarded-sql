import pytest

from app.rbac import POLICIES
from app.sql_guard import SqlGuardError, guard_sql

ADMIN, ANALYST, VIEWER = POLICIES["admin"], POLICIES["analyst"], POLICIES["viewer"]


def ok(sql, policy=ADMIN, max_rows=100):
    return guard_sql(sql, policy, max_rows)


def denied(sql, policy=ADMIN) -> str:
    with pytest.raises(SqlGuardError) as e:
        guard_sql(sql, policy, 100)
    return e.value.code


class TestStatementShape:
    @pytest.mark.parametrize(
        "sql",
        [
            "DROP TABLE dbo.vendors",
            "DELETE FROM dbo.vendors",
            "UPDATE dbo.vendors SET is_active = 0",
            "INSERT INTO dbo.vendors (vendor_id) VALUES (1)",
            "TRUNCATE TABLE dbo.vendors",
            "EXEC sp_who",
            "CREATE TABLE x (a INT)",
            "GRANT SELECT ON dbo.vendors TO public",
            "MERGE dbo.vendors AS t USING dbo.projects AS s ON 1=1 WHEN MATCHED THEN DELETE;",
        ],
    )
    def test_non_select_refused(self, sql):
        assert denied(sql) in {"forbidden_statement", "parse_error"}

    def test_multiple_statements_refused(self):
        assert denied("SELECT vendor_name FROM dbo.vendors; DROP TABLE dbo.vendors") == "multiple_statements"

    def test_comment_smuggling_refused(self):
        assert (
            denied("SELECT vendor_name FROM dbo.vendors /* hi */ ; DELETE FROM dbo.vendors --") == "multiple_statements"
        )

    def test_select_into_refused(self):
        assert denied("SELECT vendor_name INTO dbo.copy FROM dbo.vendors") == "forbidden_statement"

    def test_temp_table_refused(self):
        assert denied("SELECT vendor_name INTO #t FROM dbo.vendors") == "forbidden_statement"

    def test_variables_refused(self):
        assert denied("SELECT @@version") == "forbidden_statement"

    def test_empty_and_huge(self):
        assert denied("") == "invalid_sql"
        assert denied("SELECT 1 " + " " * 9000) == "invalid_sql"

    def test_garbage(self):
        assert denied("SELEKT * FRM vendors") in {"parse_error", "forbidden_statement"}


class TestSources:
    def test_system_catalog_refused(self):
        assert denied("SELECT name FROM sys.tables") == "forbidden_table"
        assert denied("SELECT table_name FROM INFORMATION_SCHEMA.TABLES") == "forbidden_table"

    def test_cross_database_refused(self):
        assert denied("SELECT vendor_name FROM other.dbo.vendors") == "forbidden_source"

    def test_unknown_table(self):
        assert denied("SELECT x FROM dbo.salaries") == "unknown_table"

    def test_table_function_refused(self):
        assert denied("SELECT * FROM OPENQUERY(srv, 'select 1')") in {
            "forbidden_function",
            "forbidden_source",
            "parse_error",
        }

    def test_unknown_function_refused(self):
        assert denied("SELECT xp_cmdshell('dir')") == "forbidden_function"

    def test_cte_names_are_not_tables(self):
        g = ok("WITH t AS (SELECT vendor_id FROM dbo.vendors) SELECT COUNT(*) AS n FROM t")
        assert g.tables == {"vendors"}


class TestRbac:
    def test_viewer_tables(self):
        ok("SELECT vendor_name FROM dbo.vendors", VIEWER)
        ok("SELECT project_code FROM dbo.projects", VIEWER)
        assert denied("SELECT po_number FROM dbo.purchase_orders", VIEWER) == "table_not_permitted"
        assert denied("SELECT COUNT(*) FROM dbo.invoices", VIEWER) == "table_not_permitted"

    def test_viewer_join_to_forbidden_table(self):
        sql = "SELECT v.vendor_name FROM dbo.vendors v JOIN dbo.purchase_orders p ON p.vendor_id = v.vendor_id"
        assert denied(sql, VIEWER) == "table_not_permitted"

    def test_analyst_invoice_financials_refused(self):
        assert denied("SELECT SUM(total_gbp) FROM dbo.invoices", ANALYST) == "column_not_permitted"
        assert denied("SELECT amount_gbp FROM invoices WHERE status = 'Paid'", ANALYST) == "column_not_permitted"

    def test_analyst_financials_in_where_refused(self):
        assert denied("SELECT invoice_number FROM dbo.invoices WHERE tax_gbp > 10", ANALYST) == "column_not_permitted"

    def test_analyst_financials_through_subquery_refused(self):
        assert denied("SELECT x.amount_gbp FROM (SELECT * FROM dbo.invoices) x", ANALYST) == "column_not_permitted"

    def test_analyst_star_expands_to_permitted_columns_only(self):
        g = ok("SELECT * FROM dbo.invoices", ANALYST)
        assert "amount_gbp" not in g.sql and "total_gbp" not in g.sql
        assert "invoice_number" in g.sql

    def test_analyst_non_financial_invoice_columns(self):
        g = ok("SELECT status, COUNT(*) AS n FROM dbo.invoices GROUP BY status", ANALYST)
        assert g.columns == {"invoices.status"}

    def test_admin_everything(self):
        ok("SELECT SUM(total_gbp) AS t FROM dbo.invoices")

    def test_unknown_column(self):
        assert denied("SELECT salary FROM dbo.vendors") == "unknown_column"


class TestRowCap:
    def test_top_added(self):
        assert ok("SELECT vendor_name FROM dbo.vendors").sql.startswith("SELECT TOP 100 ")

    def test_top_reduced(self):
        assert "TOP 100" in ok("SELECT TOP 5000 vendor_name FROM dbo.vendors").sql

    def test_smaller_top_kept(self):
        assert "TOP 5 " in ok("SELECT TOP 5 vendor_name FROM dbo.vendors").sql

    def test_fetch_capped(self):
        sql = ok("SELECT vendor_name FROM dbo.vendors ORDER BY vendor_name OFFSET 0 ROWS FETCH NEXT 1000 ROWS ONLY").sql
        assert "FETCH NEXT 100 ROWS ONLY" in sql

    def test_percent_refused(self):
        assert denied("SELECT TOP 50 PERCENT vendor_name FROM dbo.vendors") == "forbidden_limit"

    def test_union_wrapped(self):
        sql = ok("SELECT region FROM dbo.vendors UNION SELECT region FROM dbo.projects ORDER BY region").sql
        assert sql.startswith("SELECT TOP 100 * FROM (") and sql.endswith("ORDER BY region")


def test_allowed_functions():
    ok(
        "SELECT YEAR(order_date) AS y, MONTH(order_date) AS m, COUNT(*) AS n FROM dbo.purchase_orders "
        "GROUP BY YEAR(order_date), MONTH(order_date)"
    )
    ok("SELECT EOMONTH(order_date) AS m FROM dbo.purchase_orders")
    ok("SELECT ROUND(AVG(CAST(total_amount_gbp AS DECIMAL(18,2))), 2) AS a FROM dbo.purchase_orders")
    ok("SELECT DATEDIFF(day, invoice_date, paid_date) AS d FROM dbo.invoices")


def test_count_star_rewritten_for_column_restricted_table():
    g = ok("SELECT COUNT(*) AS n FROM dbo.invoices", ANALYST)
    assert "COUNT(invoices.invoice_id)" in g.sql
    # unrestricted tables and admins are left alone
    assert "COUNT(*)" in ok("SELECT COUNT(*) AS n FROM dbo.vendors", ANALYST).sql
    assert "COUNT(*)" in ok("SELECT COUNT(*) AS n FROM dbo.invoices", ADMIN).sql
