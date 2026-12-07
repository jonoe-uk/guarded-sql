package dev.jonoe.guardedsql.engine;

import dev.jonoe.guardedsql.audit.AuditEvent;
import dev.jonoe.guardedsql.audit.AuditLog;
import dev.jonoe.guardedsql.datasource.QueryResult;
import dev.jonoe.guardedsql.llm.HistoryTurn;
import dev.jonoe.guardedsql.llm.ModelConfig;
import dev.jonoe.guardedsql.llm.ProviderException;
import dev.jonoe.guardedsql.llm.Usage;
import dev.jonoe.guardedsql.security.Principal;
import dev.jonoe.guardedsql.store.Conversation;
import dev.jonoe.guardedsql.store.ConversationStore;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Runs one question and emits the same SSE events as the Python API: meta, sql, rows, token*, error, done. */
public class ChatService {
    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private final QueryEngine engine;
    private final ConversationStore conversations;
    private final AuditLog audit;

    public ChatService(QueryEngine engine, ConversationStore conversations, AuditLog audit) {
        this.engine = engine;
        this.conversations = conversations;
        this.audit = audit;
    }

    public void ask(Principal principal, String question, String modelId, Conversation conversation,
                    String requestId, BiConsumer<String, Map<String, Object>> emit) {
        long started = System.nanoTime();
        ModelConfig cfg = engine.models().config(modelId);
        emit.accept("meta", map("request_id", requestId, "conversation_id", conversation.id, "model", modelId,
                "model_label", cfg.label(), "role", principal.role().id(), "backend", "java"));

        List<HistoryTurn> history = conversation.snapshot().stream().filter(t -> t.sql != null)
                .map(t -> new HistoryTurn(t.question, t.sql)).toList();
        AuditEvent ev = new AuditEvent(requestId, principal.subject(), principal.email(), principal.role().id(), modelId,
                question, "error");
        Conversation.Turn turn = new Conversation.Turn(question);
        Usage usage = Usage.ZERO;
        try {
            Plan plan = engine.plan(question, principal.policy(), modelId, history);
            usage = plan.usage();
            ev.generatedSql = plan.generatedSql().isEmpty() ? null : String.join("\n-- retry --\n", plan.generatedSql());
            if (plan.guarded() != null) {
                ev.executedSql = plan.guarded().sql();
                emit.accept("sql", map("sql", plan.guarded().sql(), "generated_sql", plan.draft().sql(),
                        "explanation", plan.draft().explanation(), "attempts", plan.attempts()));
            }
            if (plan.errorCode() != null) {
                String code = plan.errorCode();
                ev.outcome = "not_answerable".equals(code) ? "refused_model"
                        : ("db_error".equals(code) || "query_timeout".equals(code)) ? "error" : "refused_guard";
                ev.errorCode = code;
                turn.error = plan.errorMessage();
                turn.answer.append(plan.errorMessage());
                if ("not_answerable".equals(code)) {
                    emit.accept("token", map("text", plan.errorMessage()));
                } else {
                    emit.accept("error", map("code", code, "message", plan.errorMessage(), "sql", plan.draft().sql()));
                }
            } else {
                QueryResult r = plan.result();
                turn.sql = plan.guarded().sql();
                turn.columns = r.columns();
                turn.rows = r.rows();
                turn.truncated = r.truncated();
                ev.rowCount = r.rowCount();
                ev.outcome = plan.cached() ? "cached" : "answered";
                emit.accept("rows", map("columns", r.columns(), "rows", r.rows(), "row_count", r.rowCount(),
                        "truncated", r.truncated(), "elapsed_ms", r.elapsedMs(), "cached", plan.cached()));
                int n = engine.summaryMaxRows();
                List<List<Object>> head = r.rows().subList(0, Math.min(n, r.rows().size()));
                Usage s = engine.models().provider(modelId).streamSummary(question, plan.guarded().sql(), r.columns(),
                        head, r.truncated() || r.rowCount() > n, text -> {
                            turn.answer.append(text);
                            emit.accept("token", map("text", text));
                        });
                usage = usage.plus(s);
            }
        } catch (ProviderException e) {
            ev.outcome = "error";
            ev.errorCode = e.code();
            turn.error = e.getMessage();
            emit.accept("error", map("code", e.code(), "message", e.getMessage()));
        } catch (RuntimeException e) {
            log.error("chat pipeline failed", e);
            ev.outcome = "error";
            ev.errorCode = "internal_error";
            turn.error = "internal error";
            emit.accept("error", map("code", "internal_error", "message", "something went wrong"));
        } finally {
            long latency = (System.nanoTime() - started) / 1_000_000;
            double cost = usage.costUsd(cfg.pricing());
            ev.servedBy = usage.servedBy().isEmpty() ? null : usage.servedBy();
            ev.latencyMs = latency;
            ev.inputTokens = usage.totalInput();
            ev.outputTokens = usage.outputTokens();
            ev.costUsd = cost;
            conversations.append(conversation, turn);
            audit.record(ev);
            log.info("question answered outcome={} model={} latency_ms={} cost_usd={}", ev.outcome, modelId, latency, cost);
            emit.accept("done", map("latency_ms", latency, "cost_usd", cost, "served_by", usage.servedBy(),
                    "usage", map("input_tokens", usage.totalInput(), "output_tokens", usage.outputTokens())));
        }
    }

    static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
