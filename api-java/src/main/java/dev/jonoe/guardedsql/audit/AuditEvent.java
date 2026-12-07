package dev.jonoe.guardedsql.audit;

/** One audit record; the same fields as the Python API's audit_log table. */
public class AuditEvent {
    public final String requestId;
    public final String userSub;
    public final String userEmail;
    public final String role;
    public final String model;
    public final String question;
    public String outcome;
    public String servedBy;
    public String generatedSql;
    public String executedSql;
    public String errorCode;
    public Integer rowCount;
    public Long latencyMs;
    public Long inputTokens;
    public Long outputTokens;
    public Double costUsd;

    public AuditEvent(String requestId, String userSub, String userEmail, String role, String model, String question,
                      String outcome) {
        this.requestId = requestId;
        this.userSub = userSub;
        this.userEmail = userEmail;
        this.role = role;
        this.model = model;
        this.question = question;
        this.outcome = outcome;
    }
}
