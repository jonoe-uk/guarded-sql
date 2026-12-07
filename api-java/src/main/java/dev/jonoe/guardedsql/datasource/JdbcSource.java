package dev.jonoe.guardedsql.datasource;

import dev.jonoe.guardedsql.catalog.Role;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.List;

/** Shared JDBC execution; subclasses supply one read-only connection per role. */
public abstract class JdbcSource implements QueryDataSource {
    private final int timeoutSeconds;

    protected JdbcSource(int timeoutSeconds) {
        this.timeoutSeconds = timeoutSeconds;
    }

    protected abstract Connection connect(Role role) throws SQLException;

    @Override
    public QueryResult execute(String sql, Role role, int maxRows) {
        long start = System.nanoTime();
        try (Connection conn = connect(role)) {
            conn.setReadOnly(true);
            try (Statement st = conn.createStatement()) {
                st.setQueryTimeout(timeoutSeconds);
                st.setMaxRows(maxRows + 1);
                try (ResultSet rs = st.executeQuery(sql)) {
                    ResultSetMetaData md = rs.getMetaData();
                    List<String> columns = new ArrayList<>();
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        columns.add(md.getColumnLabel(i));
                    }
                    List<List<Object>> rows = new ArrayList<>();
                    boolean truncated = false;
                    while (rs.next()) {
                        if (rows.size() == maxRows) {
                            truncated = true;
                            break;
                        }
                        List<Object> row = new ArrayList<>(columns.size());
                        for (int i = 1; i <= columns.size(); i++) {
                            row.add(jsonable(rs.getObject(i)));
                        }
                        rows.add(row);
                    }
                    return new QueryResult(columns, rows, truncated, (System.nanoTime() - start) / 1_000_000);
                }
            }
        } catch (SQLTimeoutException e) {
            throw new QueryTimeoutException("query exceeded " + timeoutSeconds + "s", e);
        } catch (SQLException e) {
            if (e.getMessage() != null && e.getMessage().toLowerCase().contains("timed out")) {
                throw new QueryTimeoutException("query exceeded " + timeoutSeconds + "s", e);
            }
            throw new DataSourceException(safeMessage(e), e);
        }
    }

    @Override
    public boolean ping() {
        try (Connection c = connect(Role.VIEWER); Statement st = c.createStatement()) {
            st.executeQuery("SELECT 1").close();
            return true;
        } catch (SQLException e) {
            return false;
        }
    }

    static Object jsonable(Object v) {
        if (v == null || v instanceof String || v instanceof Boolean || v instanceof Integer || v instanceof Long) {
            return v;
        }
        if (v instanceof Short s) {
            return s.intValue();
        }
        if (v instanceof BigDecimal d) {
            return d.doubleValue();
        }
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        if (v instanceof java.sql.Date d) {
            return d.toLocalDate().toString();
        }
        if (v instanceof java.sql.Timestamp t) {
            return t.toLocalDateTime().toString();
        }
        if (v instanceof TemporalAccessor t) {
            return t.toString();
        }
        return v.toString();
    }

    /** Keep the SQL Server message, drop driver noise and connection details. */
    static String safeMessage(SQLException e) {
        String m = e.getMessage() == null ? "database error" : e.getMessage();
        return m.length() > 300 ? m.substring(0, 300) : m;
    }
}
