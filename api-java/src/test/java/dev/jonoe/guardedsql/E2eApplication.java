package dev.jonoe.guardedsql;

import dev.jonoe.guardedsql.llm.HistoryTurn;
import dev.jonoe.guardedsql.llm.LlmProvider;
import dev.jonoe.guardedsql.llm.ModelConfig;
import dev.jonoe.guardedsql.llm.SqlDraft;
import dev.jonoe.guardedsql.llm.Usage;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Local smoke-test launcher (./gradlew bootTestRun): the real Java API on the real database, with a
 * scripted stand-in for the model so the UI can be exercised without an API key. Not used in production.
 */
public class E2eApplication {
    public static void main(String[] args) {
        SpringApplication.from(GuardedSqlApplication::main).with(ScriptedModels.class).run(args);
    }

    @TestConfiguration
    static class ScriptedModels {
        @Bean
        @Primary
        Map<String, Function<ModelConfig, LlmProvider>> scriptedProviderFactories() {
            return Map.of("anthropic", Scripted::new);
        }
    }

    static final class Scripted implements LlmProvider {
        private static final Map<String, String> SCRIPT = new LinkedHashMap<>();

        static {
            SCRIPT.put("top five vendors", "SELECT TOP 5 v.vendor_name, SUM(po.total_amount_gbp) AS total_value "
                    + "FROM dbo.purchase_orders po JOIN dbo.vendors v ON v.vendor_id = po.vendor_id "
                    + "GROUP BY v.vendor_name ORDER BY total_value DESC");
            SCRIPT.put("invoice amounts", "SELECT status, SUM(total_gbp) AS total FROM dbo.invoices GROUP BY status");
            SCRIPT.put("region", "SELECT region, COUNT(*) AS vendors FROM dbo.vendors WHERE is_active = 1 "
                    + "GROUP BY region ORDER BY vendors DESC");
        }

        private final ModelConfig config;

        Scripted(ModelConfig config) {
            this.config = config;
        }

        @Override
        public SqlResult generateSql(String question, String systemPrompt, List<HistoryTurn> history) {
            for (Map.Entry<String, String> e : SCRIPT.entrySet()) {
                if (question.toLowerCase().contains(e.getKey())) {
                    return new SqlResult(new SqlDraft(true, e.getValue(), "scripted"), new Usage(800, 60, 0, 0, config.model()));
                }
            }
            return new SqlResult(new SqlDraft(false, "", "no script for this question"), new Usage(10, 5, 0, 0, config.model()));
        }

        @Override
        public Usage streamSummary(String q, String sql, List<String> columns, List<List<Object>> rows, boolean truncated,
                                   Consumer<String> onText) {
            String text = rows.isEmpty() ? "No rows."
                    : "The query returned " + rows.size() + " rows. The top entry is " + rows.get(0).get(0) + " with "
                            + String.format("%,.2f", ((Number) rows.get(0).get(rows.get(0).size() - 1)).doubleValue()) + ".";
            for (String w : text.split(" ")) {
                try {
                    Thread.sleep(40);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
                onText.accept(w + " ");
            }
            return new Usage(800, 60, 0, 0, config.model());
        }
    }
}
