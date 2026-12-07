package dev.jonoe.guardedsql.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.BadJWTException;
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import dev.jonoe.guardedsql.catalog.Role;
import dev.jonoe.guardedsql.config.AppProperties;
import java.net.URI;
import java.net.URL;
import java.text.ParseException;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bearer-token verification, matching api/app/auth.py.
 * auth0: RS256 against the tenant JWKS (issuer, audience, expiry, max age); roles from a namespaced claim.
 * dev: HS256 tokens minted by the BFF's local role picker; refused in production (see AppProperties).
 */
public class TokenVerifier {
    private static final Set<String> REQUIRED = Set.of("exp", "iat", "sub", "iss", "aud");
    private final AppProperties p;
    private final DefaultJWTProcessor<SecurityContext> auth0Processor;

    public TokenVerifier(AppProperties p) {
        this.p = p;
        if ("auth0".equals(p.authMode())) {
            try {
                URL jwks = URI.create("https://" + p.auth0Domain() + "/.well-known/jwks.json").toURL();
                JWKSource<SecurityContext> source = JWKSourceBuilder.create(jwks).retrying(true).build();
                auth0Processor = new DefaultJWTProcessor<>();
                auth0Processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, source));
                DefaultJWTClaimsVerifier<SecurityContext> v = new DefaultJWTClaimsVerifier<>(p.auth0Audience(),
                        new JWTClaimsSet.Builder().issuer("https://" + p.auth0Domain() + "/").build(), REQUIRED);
                v.setMaxClockSkew(30);
                auth0Processor.setJWTClaimsSetVerifier(v);
            } catch (Exception e) {
                throw new IllegalStateException("invalid AUTH0_DOMAIN", e);
            }
        } else {
            auth0Processor = null;
        }
    }

    public Principal verify(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw unauthorized("missing bearer token");
        }
        String token = authorizationHeader.substring(7).trim();
        if (token.isEmpty()) {
            throw unauthorized("missing bearer token");
        }
        JWTClaimsSet claims = "auth0".equals(p.authMode()) ? auth0(token) : dev(token);
        Date iat = claims.getIssueTime();
        if (iat == null || System.currentTimeMillis() - iat.getTime() > (p.maxTokenAgeSeconds() + 30) * 1000) {
            throw unauthorized("token too old");
        }
        List<String> roles;
        try {
            List<String> raw = claims.getStringListClaim(p.rolesClaim());
            roles = raw == null ? List.of() : raw;
        } catch (ParseException e) {
            roles = List.of();
        }
        Role role = Role.highest(roles).orElseThrow(() -> new ApiException(403, "no application role assigned"));
        String ns = p.rolesClaim().substring(0, p.rolesClaim().lastIndexOf('/'));
        Object email = claims.getClaim(ns + "/email");
        if (email == null) {
            email = claims.getClaim("email");
        }
        return new Principal(claims.getSubject(), role, email instanceof String s ? s : null);
    }

    private JWTClaimsSet auth0(String token) {
        try {
            return auth0Processor.process(token, null);
        } catch (BadJWTException e) {
            throw unauthorized(e.getMessage() != null && e.getMessage().contains("xpired") ? "token expired" : "invalid token");
        } catch (Exception e) {
            throw unauthorized("invalid token");
        }
    }

    private JWTClaimsSet dev(String token) {
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())
                    || !jwt.verify(new MACVerifier(p.devJwtSecret().getBytes(java.nio.charset.StandardCharsets.UTF_8)))) {
                throw unauthorized("invalid token");
            }
            JWTClaimsSet c = jwt.getJWTClaimsSet();
            DefaultJWTClaimsVerifier<SecurityContext> v = new DefaultJWTClaimsVerifier<>("guarded-sql-api",
                    new JWTClaimsSet.Builder().issuer(p.devJwtIssuer()).build(), REQUIRED);
            v.setMaxClockSkew(5);
            v.verify(c, null);
            return c;
        } catch (BadJWTException e) {
            throw unauthorized(e.getMessage() != null && e.getMessage().contains("xpired") ? "token expired" : "invalid token");
        } catch (ParseException | JOSEException e) {
            throw unauthorized("invalid token");
        }
    }

    private static ApiException unauthorized(String detail) {
        return new ApiException(401, detail, Map.of("WWW-Authenticate", "Bearer"));
    }
}
