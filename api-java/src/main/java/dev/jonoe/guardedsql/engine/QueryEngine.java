package dev.jonoe.guardedsql.engine;

import dev.jonoe.guardedsql.catalog.RolePolicy;
import dev.jonoe.guardedsql.datasource.DataSourceException;
import dev.jonoe.guardedsql.datasource.QueryDataSource;
import dev.jonoe.guardedsql.datasource.QueryResult;
import dev.jonoe.guardedsql.datasource.QueryTimeoutException;
import dev.jonoe.guardedsql.llm.HistoryTurn;
import dev.jonoe.guardedsql.llm.LlmProvider;
import dev.jonoe.guardedsql.llm.ModelRegistry;
import dev.jonoe.guardedsql.llm.Prompts;
import dev.jonoe.guardedsql.llm.SqlDraft;
import dev.jonoe.guardedsql.llm.Usage;
import dev.jonoe.guardedsql.sql.GuardedSql;
import dev.jonoe.guardedsql.sql.SqlGuard;
import dev.jonoe.guardedsql.sql.SqlGuardException;
import dev.jonoe.guardedsql.store.TtlCache;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** NL -> SQL -> guard -> execute, with one repair attempt on fixable errors. Mirrors api/app/engine.py. */
public class QueryEngine {
    private static final Logger log = LoggerFactory.getLogger(QueryEngine.class);
    static final Set<String> REPAIRABLE = Set.of("parse_error", "unknown_column", "unknown_table", "db_error");

    private final QueryDataSource dataSource;
    private final ModelRegistry models;
    private final TtlCache<QueryResult> results;
    private final SqlGuard guard = new SqlGuard();
    private final int maxRows;
    private final int summaryMaxRows;

    public QueryEngine(QueryDataSource dataSource, ModelRegistry models, TtlCache<QueryResult> results,
                       int maxRows, int summaryMaxRows) {
        this.dataSource = dataSource;
        this.models = models;
        this.results = results;
        this.maxRows = maxRows;
        this.summaryMaxRows = summaryMaxRows;
    }

    public ModelRegistry models() {
        return models;
    }

    public QueryDataSource dataSource() {
        return dataSource;
    }

    public int summaryMaxRows() {
        return summaryMaxRows;
    }

    public static String resultCacheKey(String role, String sql) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest((role + "\u0000" + sql).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(h);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record Executed(QueryResult result, boolean cached) {}

    private Executed execute(GuardedSql g, RolePolicy policy) {
        String key = resultCacheKey(policy.role().id(), g.sql());
        QueryResult hit = results.get(key);
        if (hit != null) {
            return new Executed(hit, true);
        }
        QueryResult r = dataSource.execute(g.sql(), policy.role(), maxRows);
        results.put(key, r);
        return new Executed(r, false);
    }

    public Plan plan(String question, RolePolicy policy, String modelId, List<HistoryTurn> history) {
        LlmProvider provider = models.provider(modelId);
        String system = Prompts.sqlSystemPrompt(policy, maxRows);
        Usage usage = Usage.ZERO;
        List<HistoryTurn> turns = new ArrayList<>(history);
        List<String> generated = new ArrayList<>();
        String prompt = question;
        int maxAttempts = 2;
        for (int attempt = 1; ; attempt++) {
            LlmProvider.SqlResult r = provider.generateSql(prompt, system, turns);
            usage = usage.plus(r.usage());
            SqlDraft draft = r.draft();
            if (!draft.answerable() || draft.sql().isBlank()) {
                String msg = draft.explanation().isBlank()
                        ? "this question can't be answered from the data you can access" : draft.explanation();
                return new Plan(draft, null, null, usage, attempt, "not_answerable", msg, false, generated);
            }
            generated.add(draft.sql());
            GuardedSql guarded = null;
            String code;
            String message;
            try {
                guarded = guard.guard(draft.sql(), policy, maxRows);
                Executed ex = execute(guarded, policy);
                return new Plan(draft, guarded, ex.result(), usage, attempt, null, null, ex.cached(), generated);
            } catch (SqlGuardException e) {
                code = e.code();
                message = e.getMessage();
                guarded = null;
            } catch (QueryTimeoutException e) {
                return new Plan(draft, null, null, usage, attempt, "query_timeout", e.getMessage(), false, generated);
            } catch (DataSourceException e) {
                code = "db_error";
                message = e.getMessage();
            }
            if (!REPAIRABLE.contains(code) || attempt == maxAttempts) {
                return new Plan(draft, guarded, null, usage, attempt, code, message, false, generated);
            }
            log.info("repairing sql error_code={} attempt={}", code, attempt);
            turns.add(new HistoryTurn(prompt, draft.sql()));
            prompt = "That query failed: " + message + ". Return a corrected query for the original question: " + question;
        }
    }
}
