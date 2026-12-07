package dev.jonoe.guardedsql.support;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;

public final class Tokens {
    public static final String SECRET = "test-secret-test-secret-test-secret-0123";
    public static final String ROLES = "https://guarded-sql.jonoe.dev/roles";

    public static String token(String role, String sub) {
        return token(List.of(role), sub, SECRET, "guarded-sql-api", "guarded-sql-dev", 0, 600);
    }

    public static String token(List<String> roles, String sub, String secret, String aud, String iss,
                               long iatOffsetSeconds, long ttlSeconds) {
        try {
            long now = System.currentTimeMillis();
            JWTClaimsSet c = new JWTClaimsSet.Builder().subject(sub).issuer(iss).audience(aud)
                    .issueTime(new Date(now + iatOffsetSeconds * 1000))
                    .expirationTime(new Date(now + iatOffsetSeconds * 1000 + ttlSeconds * 1000))
                    .claim(ROLES, roles).build();
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), c);
            jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Tokens() {}
}
