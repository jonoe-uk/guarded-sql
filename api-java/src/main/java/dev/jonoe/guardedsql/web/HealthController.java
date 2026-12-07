package dev.jonoe.guardedsql.web;

import dev.jonoe.guardedsql.datasource.QueryDataSource;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HealthController {
    private final QueryDataSource ds;

    public HealthController(QueryDataSource ds) {
        this.ds = ds;
    }

    @GetMapping("/health")
    Map<String, String> health() {
        return Map.of("status", "ok", "backend", "java");
    }

    @GetMapping("/ready")
    ResponseEntity<Map<String, String>> ready() {
        boolean ok = ds.ping();
        return ResponseEntity.status(ok ? 200 : 503).body(Map.of("status", ok ? "ok" : "degraded", "data_source", ds.name()));
    }
}
