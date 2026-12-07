package dev.jonoe.guardedsql.web;

import dev.jonoe.guardedsql.config.AppProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Request ID from the BFF (validated, else minted), security headers, and a structured access log line. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {
    public static final String ATTR = "gs.requestId";
    private static final Logger log = LoggerFactory.getLogger("gs.http");
    private static final Pattern ID = Pattern.compile("^[A-Za-z0-9\\-_.]{8,64}$");
    private final boolean hsts;

    public RequestIdFilter(AppProperties props) {
        this.hsts = props.production();
    }

    public static String acceptRequestId(String incoming) {
        return incoming != null && ID.matcher(incoming).matches() ? incoming : UUID.randomUUID().toString().replace("-", "");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String id = acceptRequestId(req.getHeader("X-Request-ID"));
        req.setAttribute(ATTR, id);
        MDC.put("request_id", id);
        res.setHeader("X-Request-ID", id);
        res.setHeader("X-Backend", "java");
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("X-Frame-Options", "DENY");
        res.setHeader("Referrer-Policy", "no-referrer");
        res.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
        res.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
        res.setHeader("Cross-Origin-Opener-Policy", "same-origin");
        res.setHeader("Cross-Origin-Resource-Policy", "same-origin");
        res.setHeader("Cache-Control", "no-store");
        if (hsts) {
            res.setHeader("Strict-Transport-Security", "max-age=63072000; includeSubDomains");
        }
        long start = System.nanoTime();
        try {
            chain.doFilter(req, res);
        } finally {
            if (!req.isAsyncStarted()) {
                log.info("request method={} path={} status={} duration_ms={}", req.getMethod(), req.getRequestURI(),
                        res.getStatus(), (System.nanoTime() - start) / 1_000_000);
            }
            MDC.remove("request_id");
            MDC.remove("user");
        }
    }
}
