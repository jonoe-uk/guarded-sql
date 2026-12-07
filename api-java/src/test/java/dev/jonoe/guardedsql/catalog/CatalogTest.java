package dev.jonoe.guardedsql.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import dev.jonoe.guardedsql.llm.Prompts;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class CatalogTest {
    @Test
    void catalogMatchesDdl() throws Exception {
        String ddl = Files.readString(Path.of(System.getProperty("repo.root", ".."), "data", "sql", "01_schema.sql"));
        for (Catalog.Table t : Catalog.TABLES.values()) {
            Matcher m = Pattern.compile("CREATE TABLE dbo\\." + t.name() + " \\((.*?)\\n\\);", Pattern.DOTALL).matcher(ddl);
            assertThat(m.find()).as(t.name()).isTrue();
            List<String> cols = Arrays.stream(m.group(1).strip().split("\n")).map(l -> l.strip().split("\\s+")[0]).toList();
            assertThat(cols).as(t.name()).isEqualTo(t.columnNames());
        }
    }

    @Test
    void promptOnlyContainsPermittedSchema() {
        String viewer = Prompts.schemaContext(RolePolicy.forRole(Role.VIEWER));
        assertThat(viewer).contains("dbo.vendors").doesNotContain("invoices").doesNotContain("purchase_orders");
        String analyst = Prompts.schemaContext(RolePolicy.forRole(Role.ANALYST));
        assertThat(analyst).contains("dbo.invoices").doesNotContain(" amount_gbp ").doesNotContain(" total_gbp ");
        assertThat(Prompts.schemaContext(RolePolicy.forRole(Role.ADMIN))).contains(" total_gbp ");
    }

    @Test
    void promptMentionsInjectionRule() {
        assertThat(Prompts.sqlSystemPrompt(RolePolicy.forRole(Role.VIEWER), 100)).contains("untrusted");
    }

    @Test
    void promptsMatchPythonApi() throws Exception {
        // The two backends must send the model the same instructions.
        String py = Files.readString(Path.of(System.getProperty("repo.root", ".."), "api", "app", "llm", "prompts.py"));
        for (String line : Prompts.SUMMARY_SYSTEM_PROMPT.split("\n")) {
            assertThat(py).as("summary prompt line").contains(line.strip());
        }
        for (String line : Prompts.sqlSystemPrompt(RolePolicy.forRole(Role.ADMIN), 200).split("\n")) {
            String l = line.strip();
            if (l.isEmpty() || l.startsWith("TABLE") || l.contains("--") || l.startsWith("JOIN") || l.contains("200")
                    || l.contains("2026-06-30") || l.contains(" dbo ")) {
                continue; // schema lines and interpolated values are built separately in each language
            }
            assertThat(py).as("sql prompt line").contains(l);
        }
    }
}
