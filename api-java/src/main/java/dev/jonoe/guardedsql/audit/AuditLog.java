package dev.jonoe.guardedsql.audit;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Append-only audit log in SQLite (UPDATE/DELETE blocked by triggers). Same schema as the Python API. */
public class AuditLog {
    private static final String[] SCHEMA = {
        """
        CREATE TABLE IF NOT EXISTS audit_log (
            id INTEGER PRIMARY KEY AUTOINCREMENT, ts REAL NOT NULL, request_id TEXT NOT NULL,
            user_sub TEXT NOT NULL, user_email TEXT, role TEXT NOT NULL, model TEXT NOT NULL, served_by TEXT,
            question TEXT NOT NULL, generated_sql TEXT, executed_sql TEXT, outcome TEXT NOT NULL, error_code TEXT,
            row_count INTEGER, latency_ms INTEGER, input_tokens INTEGER, output_tokens INTEGER, cost_usd REAL)""",
        "CREATE INDEX IF NOT EXISTS ix_audit_ts ON audit_log(ts)",
        "CREATE TRIGGER IF NOT EXISTS audit_no_update BEFORE UPDATE ON audit_log "
                + "BEGIN SELECT RAISE(ABORT, 'audit log is append-only'); END",
        "CREATE TRIGGER IF NOT EXISTS audit_no_delete BEFORE DELETE ON audit_log "
                + "BEGIN SELECT RAISE(ABORT, 'audit log is append-only'); END",
    };
    private final Connection conn;

    public AuditLog(String path) {
        try {
            if (!":memory:".equals(path)) {
                Path p = Path.of(path).toAbsolutePath();
                Files.createDirectories(p.getParent());
            }
            conn = DriverManager.getConnection("jdbc:sqlite:" + path);
            try (Statement st = conn.createStatement()) {
                for (String s : SCHEMA) {
                    st.execute(s);
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("could not open audit log at " + path, e);
        }
    }

    public synchronized void record(AuditEvent e) {
        String sql = "INSERT INTO audit_log (ts, request_id, user_sub, user_email, role, model, served_by, question, "
                + "generated_sql, executed_sql, outcome, error_code, row_count, latency_ms, input_tokens, output_tokens, "
                + "cost_usd) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            Object[] v = {System.currentTimeMillis() / 1000.0, e.requestId, e.userSub, e.userEmail, e.role, e.model,
                e.servedBy, e.question, e.generatedSql, e.executedSql, e.outcome, e.errorCode, e.rowCount, e.latencyMs,
                e.inputTokens, e.outputTokens, e.costUsd};
            for (int i = 0; i < v.length; i++) {
                ps.setObject(i + 1, v[i]);
            }
            ps.executeUpdate();
        } catch (SQLException ex) {
            throw new IllegalStateException("audit write failed", ex);
        }
    }

    public synchronized List<Map<String, Object>> recent(int limit, int offset) {
        try (PreparedStatement ps = conn.prepareStatement("SELECT * FROM audit_log ORDER BY id DESC LIMIT ? OFFSET ?")) {
            ps.setInt(1, limit);
            ps.setInt(2, offset);
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                List<Map<String, Object>> out = new ArrayList<>();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        row.put(md.getColumnName(i), rs.getObject(i));
                    }
                    out.add(row);
                }
                return out;
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public synchronized Map<String, Integer> stats() {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT outcome, COUNT(*) AS n FROM audit_log GROUP BY outcome")) {
            Map<String, Integer> out = new LinkedHashMap<>();
            while (rs.next()) {
                out.put(rs.getString(1), rs.getInt(2));
            }
            return out;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Test hook: raw statement against the log (used to prove UPDATE/DELETE are blocked). */
    synchronized void executeRaw(String sql) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }
}
