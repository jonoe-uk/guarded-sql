package dev.jonoe.guardedsql.datasource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jonoe.guardedsql.catalog.Role;
import dev.jonoe.guardedsql.catalog.RolePolicy;
import dev.jonoe.guardedsql.config.AppProperties;
import dev.jonoe.guardedsql.sql.SqlGuard;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** Runs against the seeded SQL Server (docker compose / CI service). */
@EnabledIfEnvironmentVariable(named = "LOCAL_ADMIN_PASSWORD", matches = ".+")
class SqlServerIntegrationTest {
    static LocalSqlServerSource ds(int timeout) {
        return new LocalSqlServerSource(new AppProperties("test", "dev", "", "", "r", "z".repeat(40), "i", 900, "local",
                System.getenv().getOrDefault("MSSQL_HOST", "localhost"), 1433, "guarded_sql",
                System.getenv("LOCAL_VIEWER_PASSWORD"), System.getenv("LOCAL_ANALYST_PASSWORD"),
                System.getenv("LOCAL_ADMIN_PASSWORD"), "", "", "", "", "", "", "", "", "", timeout, 200, "", "x", 50, 60, 60,
                20, 5, List.of(), ":memory:", ""));
    }

    final LocalSqlServerSource ds = ds(15);
    final SqlGuard guard = new SqlGuard();

    @Test
    void guardedQueryRuns() {
        String sql = guard.guard("SELECT region, COUNT(*) AS n FROM dbo.vendors GROUP BY region",
                RolePolicy.forRole(Role.VIEWER), 50).sql();
        QueryResult r = ds.execute(sql, Role.VIEWER, 50);
        assertThat(r.rows().stream().mapToInt(row -> ((Number) row.get(1)).intValue()).sum()).isEqualTo(120);
    }

    @Test
    void rowCapAndTruncation() {
        QueryResult r = ds.execute("SELECT TOP 20 vendor_name FROM dbo.vendors", Role.VIEWER, 10);
        assertThat(r.rowCount()).isEqualTo(10);
        assertThat(r.truncated()).isTrue();
    }

    @Test
    void warehouseDeniesViewerEvenWithoutGuard() {
        assertThatThrownBy(() -> ds.execute("SELECT COUNT(*) FROM dbo.invoices", Role.VIEWER, 10))
                .isInstanceOf(DataSourceException.class).hasMessageContaining("permission");
    }

    @Test
    void warehouseColumnSecurityForAnalyst() {
        assertThatThrownBy(() -> ds.execute("SELECT SUM(total_gbp) FROM dbo.invoices", Role.ANALYST, 10))
                .hasMessageContaining("permission");
        String sql = guard.guard("SELECT COUNT(*) AS n FROM dbo.invoices", RolePolicy.forRole(Role.ANALYST), 10).sql();
        assertThat(((Number) ds.execute(sql, Role.ANALYST, 10).rows().get(0).get(0)).intValue()).isPositive();
    }

    @Test
    void rowLevelSecurityHidesConfidentialProjects() {
        int admin = ((Number) ds.execute("SELECT COUNT(*) FROM dbo.projects", Role.ADMIN, 10).rows().get(0).get(0)).intValue();
        int viewer = ((Number) ds.execute("SELECT COUNT(*) FROM dbo.projects", Role.VIEWER, 10).rows().get(0).get(0)).intValue();
        int conf = ((Number) ds.execute("SELECT COUNT(*) FROM dbo.projects WHERE is_confidential = 1", Role.ADMIN, 10)
                .rows().get(0).get(0)).intValue();
        assertThat(viewer).isEqualTo(admin - conf);
    }

    @Test
    void readOnlyLoginCannotWrite() {
        assertThatThrownBy(() -> ds.execute("DELETE FROM dbo.vendors", Role.ADMIN, 10)).isInstanceOf(DataSourceException.class);
    }

    @Test
    void queryTimeout() {
        assertThatThrownBy(() -> ds(1).execute("WAITFOR DELAY '00:00:03'; SELECT 1", Role.VIEWER, 10))
                .isInstanceOf(QueryTimeoutException.class);
    }

    @Test
    void decimalsAndDatesAreJsonFriendly() {
        List<Object> row = ds.execute("SELECT TOP 1 budget_gbp, start_date FROM dbo.projects ORDER BY project_id", Role.ADMIN, 1)
                .rows().get(0);
        assertThat(row.get(0)).isInstanceOf(Double.class);
        assertThat(row.get(1)).isInstanceOf(String.class);
    }
}
