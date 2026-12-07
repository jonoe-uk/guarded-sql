package dev.jonoe.guardedsql.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.jonoe.guardedsql.catalog.Role;
import dev.jonoe.guardedsql.config.AppProperties;
import dev.jonoe.guardedsql.support.Tokens;
import java.util.List;
import org.junit.jupiter.api.Test;

class TokenVerifierTest {

    static AppProperties props(String env, String mode, String secret) {
        return new AppProperties(env, mode, "", "", Tokens.ROLES, secret, "guarded-sql-dev", 900, "local", "localhost",
                1433, "db", "", "", "", "", "", "", "", "", "", "", "", "", 15, 200, "classpath:models.yaml",
                "claude-sonnet-5-5", 50, 60, 60, 20, 5, List.of("http://localhost:3000"), ":memory:", "../regression");
    }

    final TokenVerifier v = new TokenVerifier(props("test", "dev", Tokens.SECRET));

    int status(String token) {
        try {
            v.verify("Bearer " + token);
            return 200;
        } catch (ApiException e) {
            return e.status();
        }
    }

    @Test
    void validToken() {
        Principal p = v.verify("Bearer " + Tokens.token("analyst", "user-1"));
        assertThat(p.role()).isEqualTo(Role.ANALYST);
        assertThat(p.subject()).isEqualTo("user-1");
    }

    @Test
    void highestRoleWins() {
        String t = Tokens.token(List.of("viewer", "admin"), "u", Tokens.SECRET, "guarded-sql-api", "guarded-sql-dev", 0, 600);
        assertThat(v.verify("Bearer " + t).role()).isEqualTo(Role.ADMIN);
    }

    @Test
    void noRoleForbidden() {
        String t = Tokens.token(List.of("superuser"), "u", Tokens.SECRET, "guarded-sql-api", "guarded-sql-dev", 0, 600);
        assertThat(status(t)).isEqualTo(403);
    }

    @Test
    void rejectedTokens() {
        assertThat(status(Tokens.token(List.of("viewer"), "u", Tokens.SECRET, "guarded-sql-api", "guarded-sql-dev", -700, 600)))
                .isEqualTo(401); // expired
        assertThat(status(Tokens.token(List.of("viewer"), "u", Tokens.SECRET, "someone-else", "guarded-sql-dev", 0, 600)))
                .isEqualTo(401); // audience
        assertThat(status(Tokens.token(List.of("viewer"), "u", Tokens.SECRET, "guarded-sql-api", "evil", 0, 600)))
                .isEqualTo(401); // issuer
        assertThat(status(Tokens.token(List.of("viewer"), "u", "x".repeat(40), "guarded-sql-api", "guarded-sql-dev", 0, 600)))
                .isEqualTo(401); // signature
        assertThat(status(Tokens.token(List.of("viewer"), "u", Tokens.SECRET, "guarded-sql-api", "guarded-sql-dev", -3600, 7200)))
                .isEqualTo(401); // too old
        assertThat(status("not.a.jwt")).isEqualTo(401);
        // alg=none
        assertThat(status("eyJhbGciOiJub25lIn0.eyJzdWIiOiJ4In0.")).isEqualTo(401);
    }

    @Test
    void devModeForbiddenInProduction() {
        assertThatThrownBy(() -> props("production", "dev", "y".repeat(40))).hasMessageContaining("not allowed");
    }

    @Test
    void shortDevSecretRejected() {
        assertThatThrownBy(() -> props("development", "dev", "short")).hasMessageContaining("32");
    }

    @Test
    void rateLimiter() {
        RateLimiter rl = new RateLimiter(60, 2);
        assertThat(rl.check("u", 0).allowed()).isTrue();
        assertThat(rl.check("u", 0).allowed()).isTrue();
        RateLimiter.Decision d = rl.check("u", 0);
        assertThat(d.allowed()).isFalse();
        assertThat(d.retryAfterSeconds()).isPositive();
        assertThat(rl.check("u", 1.1).allowed()).isTrue();
        assertThat(rl.check("other", 0).allowed()).isTrue();
    }
}
