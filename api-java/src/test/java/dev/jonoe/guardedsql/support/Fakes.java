package dev.jonoe.guardedsql.support;

import dev.jonoe.guardedsql.catalog.Role;
import dev.jonoe.guardedsql.datasource.DataSourceException;
import dev.jonoe.guardedsql.datasource.QueryDataSource;
import dev.jonoe.guardedsql.datasource.QueryResult;
import dev.jonoe.guardedsql.llm.HistoryTurn;
import dev.jonoe.guardedsql.llm.LlmProvider;
import dev.jonoe.guardedsql.llm.ModelConfig;
import dev.jonoe.guardedsql.llm.SqlDraft;
import dev.jonoe.guardedsql.llm.Usage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public final class Fakes {
    /** Scripted SQL keyed by question substring; a list value is returned one item per call. */
    public static final Map<String, List<String>> SCRIPT = new LinkedHashMap<>();

    static {
        SCRIPT.put("how many vendors", List.of("SELECT COUNT(*) AS n FROM dbo.vendors"));
        SCRIPT.put("total invoice value", List.of("SELECT SUM(total_gbp) AS t FROM dbo.invoices"));
        SCRIPT.put("drop", List.of("DROP TABLE dbo.vendors"));
        SCRIPT.put("impossible", List.of());
        SCRIPT.put("repair", List.of("SELECT nope FROM dbo.vendors", "SELECT COUNT(*) AS n FROM dbo.vendors"));
    }

    public static final class Provider implements LlmProvider {
        public final List<String> questions = new ArrayList<>();
        public final List<List<HistoryTurn>> histories = new ArrayList<>();
        private final Map<String, Integer> counters = new HashMap<>();

        @Override
        public synchronized SqlResult generateSql(String question, String systemPrompt, List<HistoryTurn> history) {
            questions.add(question);
            histories.add(List.copyOf(history));
            for (Map.Entry<String, List<String>> e : SCRIPT.entrySet()) {
                if (question.toLowerCase().contains(e.getKey())) {
                    if (e.getValue().isEmpty()) {
                        return new SqlResult(new SqlDraft(false, "", "not possible"), new Usage(10, 5, 0, 0, ""));
                    }
                    int i = counters.merge(e.getKey(), 1, Integer::sum) - 1;
                    String sql = e.getValue().get(Math.min(i, e.getValue().size() - 1));
                    return new SqlResult(new SqlDraft(true, sql, "scripted"), new Usage(100, 20, 0, 0, "fake"));
                }
            }
            return new SqlResult(new SqlDraft(false, "", "no script"), new Usage(10, 5, 0, 0, ""));
        }

        @Override
        public Usage streamSummary(String q, String sql, List<String> columns, List<List<Object>> rows, boolean truncated,
                                   Consumer<String> onText) {
            for (String chunk : List.of("There ", "are ", rows.size() + " rows.")) {
                onText.accept(chunk);
            }
            return new Usage(50, 10, 0, 0, "fake");
        }
    }

    public static final class DataSource implements QueryDataSource {
        public final List<String> executed = new ArrayList<>();
        public final List<Role> roles = new ArrayList<>();
        public volatile RuntimeException error;

        @Override
        public String name() {
            return "fake";
        }

        @Override
        public synchronized QueryResult execute(String sql, Role role, int maxRows) {
            executed.add(sql);
            roles.add(role);
            if (error != null) {
                throw error;
            }
            return new QueryResult(List.of("n"), List.of(List.of(120)), false, 3);
        }

        @Override
        public boolean ping() {
            return true;
        }

        public static DataSourceException denied() {
            return new DataSourceException("The SELECT permission was denied", null);
        }
    }

    public static ModelConfig.Pricing pricing() {
        return new ModelConfig.Pricing(1, 2, 0);
    }

    private Fakes() {}
}
