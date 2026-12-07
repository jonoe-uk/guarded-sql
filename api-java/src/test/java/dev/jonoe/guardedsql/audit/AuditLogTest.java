package dev.jonoe.guardedsql.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;

class AuditLogTest {
    @Test
    void appendOnly() {
        AuditLog log = new AuditLog(":memory:");
        log.record(new AuditEvent("r1", "u", null, "viewer", "m", "q", "answered"));
        assertThat(log.recent(10, 0)).hasSize(1);
        assertThat(log.stats()).containsEntry("answered", 1);
        assertThatThrownBy(() -> log.executeRaw("DELETE FROM audit_log")).isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> log.executeRaw("UPDATE audit_log SET outcome = 'x'")).isInstanceOf(SQLException.class);
    }
}
