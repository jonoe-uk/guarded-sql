package dev.jonoe.guardedsql.web;

import dev.jonoe.guardedsql.security.ApiException;
import dev.jonoe.guardedsql.security.Principal;
import dev.jonoe.guardedsql.security.TokenVerifier;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/** Resolves the caller from the Authorization header; roles are enforced here, not only in the UI. */
@Component
public class Auth {
    private final TokenVerifier verifier;

    public Auth(TokenVerifier verifier) {
        this.verifier = verifier;
    }

    public Principal principal(HttpServletRequest req) {
        Principal p = verifier.verify(req.getHeader("Authorization"));
        MDC.put("user", p.subject());
        return p;
    }

    public Principal admin(HttpServletRequest req) {
        Principal p = principal(req);
        if (!p.policy().canViewAdmin()) {
            throw new ApiException(403, "admin role required");
        }
        return p;
    }
}
