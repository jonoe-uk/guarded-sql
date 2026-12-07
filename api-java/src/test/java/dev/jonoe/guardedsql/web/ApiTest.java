package dev.jonoe.guardedsql.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jonoe.guardedsql.audit.AuditLog;
import dev.jonoe.guardedsql.llm.LlmProvider;
import dev.jonoe.guardedsql.llm.ModelConfig;
import dev.jonoe.guardedsql.support.Fakes;
import dev.jonoe.guardedsql.support.Tokens;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class ApiTest {

    static Path tmp;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws Exception {
        tmp = Files.createTempDirectory("gs-java");
        r.add("gs.dev-jwt-secret", () -> Tokens.SECRET);
        r.add("gs.app-env", () -> "test");
        r.add("gs.auth-mode", () -> "dev");
        r.add("gs.rate-limit-burst", () -> "3");
        r.add("gs.rate-limit-per-minute", () -> "60");
        r.add("gs.audit-db-path", () -> tmp.resolve("audit.db").toString());
        r.add("gs.regression-dir", () -> tmp.resolve("regression").toString());
    }

    @TestConfiguration
    static class Fakes2 {
        @Bean
        @Primary
        Fakes.DataSource fakeDataSource() {
            return new Fakes.DataSource();
        }

        @Bean
        List<Fakes.Provider> createdProviders() {
            return new ArrayList<>();
        }

        @Bean
        @Primary
        Map<String, Function<ModelConfig, LlmProvider>> fakeProviderFactories(List<Fakes.Provider> created) {
            return Map.of("anthropic", cfg -> {
                Fakes.Provider p = new Fakes.Provider();
                created.add(p);
                return p;
            });
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired Fakes.DataSource ds;
    @Autowired AuditLog audit;
    @Autowired List<Fakes.Provider> providers;

    @BeforeEach
    void reset() {
        ds.error = null;
    }

    static String bearer(String role, String sub) {
        return "Bearer " + Tokens.token(role, sub);
    }

    record Sse(MvcResult result, List<Map.Entry<String, JsonNode>> events) {
        JsonNode first(String name) {
            return events.stream().filter(e -> e.getKey().equals(name)).map(Map.Entry::getValue).findFirst().orElseThrow();
        }

        List<String> names() {
            return events.stream().map(Map.Entry::getKey).toList();
        }
    }

    Sse ask(String token, String question, String extraJson) throws Exception {
        String body = "{\"question\":" + json.writeValueAsString(question) + (extraJson == null ? "" : "," + extraJson) + "}";
        MvcResult started = mvc.perform(post("/v1/chat").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
        if (started.getResponse().getStatus() != 200) {
            return new Sse(started, List.of());
        }
        MvcResult r = mvc.perform(asyncDispatch(started)).andReturn();
        List<Map.Entry<String, JsonNode>> events = new ArrayList<>();
        for (String block : r.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8).trim().split("\n\n")) {
            String[] lines = block.split("\n");
            events.add(Map.entry(lines[0].substring(7), json.readTree(lines[1].substring(6))));
        }
        return new Sse(r, events);
    }

    @Test
    void healthAndSecurityHeaders() throws Exception {
        mvc.perform(get("/health").header("X-Request-ID", "req-12345678"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-ID", "req-12345678"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("X-Backend", "java"));
    }

    @Test
    void badRequestIdReplaced() throws Exception {
        String id = mvc.perform(get("/health").header("X-Request-ID", "bad id"))
                .andReturn().getResponse().getHeader("X-Request-ID");
        assertThat(id).hasSize(32).isNotEqualTo("bad id");
    }

    @Test
    void requiresAuth() throws Exception {
        mvc.perform(get("/v1/me")).andExpect(status().isUnauthorized());
        mvc.perform(post("/v1/chat").contentType(MediaType.APPLICATION_JSON).content("{\"question\":\"hi there\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void me() throws Exception {
        mvc.perform(get("/v1/me").header("Authorization", bearer("analyst", "u1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("analyst"))
                .andExpect(jsonPath("$.can_view_admin").value(false))
                .andExpect(jsonPath("$.tables.invoices[?(@ == 'amount_gbp')]").isEmpty());
    }

    @Test
    void models() throws Exception {
        mvc.perform(get("/v1/models").header("Authorization", bearer("viewer", "u1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("claude-sonnet-5-5"))
                .andExpect(jsonPath("$[0].effort").value("medium"))
                .andExpect(jsonPath("$[0].default").value(true));
    }

    @Test
    void chatHappyPath() throws Exception {
        Sse s = ask(bearer("viewer", "u1"), "How many vendors are there?", null);
        assertThat(s.result().getResponse().getContentType()).startsWith("text/event-stream");
        assertThat(s.names().get(0)).isEqualTo("meta");
        assertThat(s.names()).contains("sql", "rows", "token").last().isEqualTo("done");
        assertThat(s.first("meta").get("backend").asText()).isEqualTo("java");
        String sql = s.first("sql").get("sql").asText();
        assertThat(sql).startsWith("SELECT TOP 200");
        assertThat(s.first("rows").get("rows").get(0).get(0).asInt()).isEqualTo(120);
        assertThat(ds.roles.get(0).id()).isEqualTo("viewer");
        Map<String, Object> row = audit.recent(1, 0).get(0);
        assertThat(row.get("outcome")).isEqualTo("answered");
        assertThat(row.get("executed_sql")).isEqualTo(sql);
        assertThat(row.get("request_id")).isEqualTo(s.result().getResponse().getHeader("X-Request-ID"));
    }

    @Test
    void guardBlocksForbiddenColumnForAnalyst() throws Exception {
        Sse s = ask(bearer("analyst", "u1"), "What is the total invoice value?", null);
        assertThat(s.first("error").get("code").asText()).isEqualTo("column_not_permitted");
        assertThat(ds.executed).isEmpty();
        assertThat(audit.recent(1, 0).get(0).get("outcome")).isEqualTo("refused_guard");
    }

    @Test
    void guardBlocksDdl() throws Exception {
        Sse s = ask(bearer("admin", "u1"), "please drop everything", null);
        assertThat(s.first("error").get("code").asText()).isEqualTo("forbidden_statement");
        assertThat(ds.executed).isEmpty();
    }

    @Test
    void notAnswerable() throws Exception {
        Sse s = ask(bearer("admin", "u1"), "something impossible", null);
        assertThat(s.names()).contains("token");
        assertThat(audit.recent(1, 0).get(0).get("outcome")).isEqualTo("refused_model");
    }

    @Test
    void repairAttempt() throws Exception {
        Sse s = ask(bearer("admin", "u1"), "repair me", null);
        assertThat(s.first("sql").get("attempts").asInt()).isEqualTo(2);
        assertThat(s.first("sql").get("sql").asText()).contains("COUNT(*)");
    }

    @Test
    void dbErrorSurfaced() throws Exception {
        ds.error = Fakes.DataSource.denied();
        Sse s = ask(bearer("admin", "u1"), "how many vendors", null);
        assertThat(s.first("error").get("code").asText()).isEqualTo("db_error");
    }

    @Test
    void resultCacheIsRoleScoped() throws Exception {
        ask(bearer("viewer", "a"), "how many vendors", null);
        assertThat(ask(bearer("viewer", "b"), "how many vendors", null).first("rows").get("cached").asBoolean()).isTrue();
        assertThat(ask(bearer("admin", "c"), "how many vendors", null).first("rows").get("cached").asBoolean()).isFalse();
        assertThat(ds.executed).hasSize(2);
    }

    @Test
    void conversationFlowAndPrivacy() throws Exception {
        String alice = bearer("viewer", "alice");
        String conv = ask(alice, "how many vendors", null).first("meta").get("conversation_id").asText();
        Sse second = ask(alice, "how many vendors in UK", "\"conversation_id\":\"" + conv + "\",\"model\":\"claude-haiku-5-5\"");
        assertThat(second.first("meta").get("model").asText()).isEqualTo("claude-haiku-5-5");
        Fakes.Provider haiku = providers.get(providers.size() - 1);
        assertThat(haiku.histories.get(0).get(0).question()).isEqualTo("how many vendors");

        mvc.perform(get("/v1/conversations").header("Authorization", alice))
                .andExpect(jsonPath("$[0].id").value(conv)).andExpect(jsonPath("$[0].turns").value(2));
        String bob = bearer("viewer", "bob");
        mvc.perform(get("/v1/conversations/" + conv).header("Authorization", bob)).andExpect(status().isNotFound());
        assertThat(ask(bob, "how many vendors", "\"conversation_id\":\"" + conv + "\"").result().getResponse().getStatus())
                .isEqualTo(404);
        mvc.perform(delete("/v1/conversations/" + conv).header("Authorization", alice)).andExpect(status().isNoContent());
        mvc.perform(get("/v1/conversations/" + conv).header("Authorization", alice)).andExpect(status().isNotFound());
    }

    @Test
    void rateLimit() throws Exception {
        String t = bearer("viewer", "spammer");
        List<Integer> codes = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            codes.add(ask(t, "how many vendors", null).result().getResponse().getStatus());
        }
        assertThat(codes.subList(0, 3)).containsOnly(200);
        assertThat(codes).contains(429);
        MvcResult r = mvc.perform(post("/v1/chat").header("Authorization", t).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"how many vendors\"}")).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(429);
        assertThat(Integer.parseInt(r.getResponse().getHeader("Retry-After"))).isGreaterThanOrEqualTo(1);
        assertThat(audit.recent(1, 0).get(0).get("outcome")).isEqualTo("rate_limited");
    }

    @Test
    void validation() throws Exception {
        for (String body : List.of("{\"question\":\"\"}", "{\"question\":\"" + "x".repeat(1001) + "\"}",
                "{\"question\":\"ok question\",\"model\":\"../../etc\"}",
                "{\"question\":\"ok question\",\"conversation_id\":\"not-a-uuid\"}",
                "{\"question\":\"ok question\",\"unexpected\":1}",
                "{\"question\":\"hello there\",\"model\":\"gpt-zero\"}")) {
            mvc.perform(post("/v1/chat").header("Authorization", bearer("viewer", "v")).contentType(MediaType.APPLICATION_JSON)
                    .content(body)).andExpect(status().is(422));
        }
    }

    @Test
    void adminEndpoints() throws Exception {
        mvc.perform(get("/v1/admin/audit").header("Authorization", bearer("analyst", "a"))).andExpect(status().isForbidden());
        mvc.perform(get("/v1/admin/audit").header("Authorization", bearer("admin", "a")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isArray());
        mvc.perform(get("/v1/admin/regression").header("Authorization", bearer("admin", "a"))).andExpect(status().isNotFound());
        Path reports = tmp.resolve("regression").resolve("reports");
        Files.createDirectories(reports);
        Files.writeString(reports.resolve("latest.json"), "{\"models\": [], \"passed\": true}");
        mvc.perform(get("/v1/admin/regression").header("Authorization", bearer("admin", "a")))
                .andExpect(jsonPath("$.passed").value(true));
    }
}
