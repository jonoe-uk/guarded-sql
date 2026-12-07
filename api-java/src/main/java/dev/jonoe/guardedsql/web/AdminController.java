package dev.jonoe.guardedsql.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jonoe.guardedsql.audit.AuditLog;
import dev.jonoe.guardedsql.config.AppProperties;
import dev.jonoe.guardedsql.security.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@RequestMapping("/v1/admin")
public class AdminController {
    private final Auth auth;
    private final AuditLog audit;
    private final AppProperties props;
    private final ObjectMapper json;

    public AdminController(Auth auth, AuditLog audit, AppProperties props, ObjectMapper json) {
        this.auth = auth;
        this.audit = audit;
        this.props = props;
        this.json = json;
    }

    @GetMapping("/audit")
    Map<String, Object> audit(HttpServletRequest req,
                              @RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit,
                              @RequestParam(defaultValue = "0") @Min(0) @Max(100_000) int offset) {
        auth.admin(req);
        return Map.of("items", audit.recent(limit, offset), "stats", audit.stats());
    }

    @GetMapping("/regression")
    Object regression(HttpServletRequest req) throws Exception {
        auth.admin(req);
        Path reports = Path.of(props.regressionDir(), "reports");
        Path p = reports.resolve("latest-java.json");
        if (!Files.exists(p)) {
            p = reports.resolve("latest.json");
        }
        if (!Files.exists(p)) {
            throw new ApiException(404, "no regression report yet; run `gs-regress`");
        }
        return json.readValue(p.toFile(), Map.class);
    }
}
