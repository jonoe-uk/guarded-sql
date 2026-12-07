package dev.jonoe.guardedsql.datasource;

import dev.jonoe.guardedsql.catalog.Role;
import dev.jonoe.guardedsql.config.AppProperties;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;

/** SQL Server container standing in for Fabric locally and in CI. One read-only login per role. */
public class LocalSqlServerSource extends JdbcSource {
    private static final Map<Role, String> LOGINS =
            Map.of(Role.VIEWER, "gs_viewer", Role.ANALYST, "gs_analyst", Role.ADMIN, "gs_admin");
    private final AppProperties p;

    public LocalSqlServerSource(AppProperties p) {
        super(p.queryTimeoutSeconds());
        this.p = p;
    }

    @Override
    public String name() {
        return "local-sqlserver";
    }

    @Override
    protected Connection connect(Role role) throws SQLException {
        String url = "jdbc:sqlserver://" + p.mssqlHost() + ":" + p.mssqlPort() + ";databaseName=" + p.mssqlDatabase()
                + ";encrypt=true;trustServerCertificate=true;applicationIntent=ReadOnly;loginTimeout=5";
        String password = switch (role) {
            case VIEWER -> p.localViewerPassword();
            case ANALYST -> p.localAnalystPassword();
            case ADMIN -> p.localAdminPassword();
        };
        return DriverManager.getConnection(url, LOGINS.get(role), password);
    }
}
