package dev.jonoe.guardedsql.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jonoe.guardedsql.catalog.Role;
import dev.jonoe.guardedsql.catalog.RolePolicy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** The shared guard contract (contracts/guard-cases.json), also run by the Python API's tests. */
class GuardContractTest {

    private static final JsonNode DOC = load();

    private static JsonNode load() {
        try {
            Path p = Path.of(System.getProperty("repo.root", ".."), "contracts", "guard-cases.json");
            return new ObjectMapper().readTree(p.toFile());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static Stream<Arguments> cases() {
        List<Arguments> out = new ArrayList<>();
        for (JsonNode c : DOC.get("cases")) {
            String label = c.get("role").asText() + ": " + c.get("sql").asText();
            out.add(Arguments.of(Named.of(label.length() > 90 ? label.substring(0, 90) : label, c)));
        }
        return out.stream();
    }

    @ParameterizedTest
    @MethodSource("cases")
    void guardContract(JsonNode c) {
        RolePolicy policy = RolePolicy.forRole(Role.valueOf(c.get("role").asText().toUpperCase(Locale.ROOT)));
        String sql = c.get("sql").asText();
        int maxRows = DOC.get("max_rows").asInt();
        SqlGuard guard = new SqlGuard();
        if (c.get("expect").isTextual()) {
            String out = guard.guard(sql, policy, maxRows).sql().toLowerCase(Locale.ROOT);
            for (JsonNode s : c.withArray("contains")) {
                assertThat(out).contains(s.asText().toLowerCase(Locale.ROOT));
            }
            for (JsonNode s : c.withArray("excludes")) {
                assertThat(out).doesNotContain(s.asText().toLowerCase(Locale.ROOT));
            }
        } else {
            List<String> codes = new ArrayList<>();
            c.get("expect").forEach(n -> codes.add(n.asText()));
            assertThatThrownBy(() -> guard.guard(sql, policy, maxRows))
                    .isInstanceOf(SqlGuardException.class)
                    .satisfies(e -> assertThat(((SqlGuardException) e).code()).isIn(codes));
        }
    }
}
