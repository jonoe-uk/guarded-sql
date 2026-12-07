package dev.jonoe.guardedsql.web;

import dev.jonoe.guardedsql.security.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Error bodies match FastAPI's: {"detail": ...}; validation failures are 422 and never echo the input. */
@RestControllerAdvice
public class ErrorHandler {
    private static final Logger log = LoggerFactory.getLogger(ErrorHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, Object>> api(ApiException e, HttpServletRequest req) {
        HttpHeaders h = new HttpHeaders();
        e.headers().forEach(h::add);
        return ResponseEntity.status(e.status()).headers(h).body(body(e.getMessage(), req));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
        HandlerMethodValidationException.class})
    ResponseEntity<Map<String, Object>> invalid(Exception e, HttpServletRequest req) {
        List<Map<String, Object>> details = List.of(Map.of("loc", List.of("body"), "msg", "invalid request"));
        if (e instanceof MethodArgumentNotValidException m) {
            details = m.getFieldErrors().stream()
                    .map(f -> Map.<String, Object>of("loc", List.of("body", f.getField()), "msg",
                            f.getDefaultMessage() == null ? "invalid" : f.getDefaultMessage()))
                    .toList();
        }
        return ResponseEntity.status(422).body(body(details, req));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<Map<String, Object>> notFound(HttpServletRequest req) {
        return ResponseEntity.status(404).body(body("Not Found", req));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<Map<String, Object>> method(HttpServletRequest req) {
        return ResponseEntity.status(405).body(body("Method Not Allowed", req));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, Object>> unhandled(Exception e, HttpServletRequest req) {
        log.error("unhandled error", e);
        return ResponseEntity.status(500).body(body("internal error", req));
    }

    private static Map<String, Object> body(Object detail, HttpServletRequest req) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("detail", detail);
        m.put("request_id", req.getAttribute(RequestIdFilter.ATTR));
        return m;
    }
}
