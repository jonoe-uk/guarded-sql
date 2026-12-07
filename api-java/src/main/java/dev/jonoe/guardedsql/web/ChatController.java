package dev.jonoe.guardedsql.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.jonoe.guardedsql.audit.AuditEvent;
import dev.jonoe.guardedsql.audit.AuditLog;
import dev.jonoe.guardedsql.engine.ChatService;
import dev.jonoe.guardedsql.llm.ModelRegistry;
import dev.jonoe.guardedsql.security.ApiException;
import dev.jonoe.guardedsql.security.Principal;
import dev.jonoe.guardedsql.security.RateLimiter;
import dev.jonoe.guardedsql.store.Conversation;
import dev.jonoe.guardedsql.store.ConversationStore;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/** Same routes, bodies and SSE events as api/app/routes/chat.py. */
@RestController
@RequestMapping("/v1")
public class ChatController {
    private final Auth auth;
    private final ModelRegistry models;
    private final ConversationStore conversations;
    private final ChatService chat;
    private final RateLimiter limiter;
    private final AuditLog audit;
    private final ObjectMapper json;

    public ChatController(Auth auth, ModelRegistry models, ConversationStore conversations, ChatService chat,
                          RateLimiter limiter, AuditLog audit, ObjectMapper json) {
        this.auth = auth;
        this.models = models;
        this.conversations = conversations;
        this.chat = chat;
        this.limiter = limiter;
        this.audit = audit;
        this.json = json;
    }

    @GetMapping("/me")
    Map<String, Object> me(HttpServletRequest req) {
        Principal p = auth.principal(req);
        Map<String, List<String>> tables = new TreeMap<>();
        p.policy().columns().forEach((t, cols) -> tables.put(t, cols.stream().sorted().toList()));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("subject", p.subject());
        m.put("email", p.email());
        m.put("role", p.role().id());
        m.put("tables", tables);
        m.put("can_view_admin", p.policy().canViewAdmin());
        return m;
    }

    @GetMapping("/models")
    List<Map<String, Object>> models(HttpServletRequest req) {
        auth.principal(req);
        return models.list().stream().map(m -> Map.<String, Object>of("id", m.id(), "label", m.label(),
                "description", m.description(), "effort", m.sqlEffort(),
                "default", m.id().equals(models.defaultModel()))).toList();
    }

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<StreamingResponseBody> chat(@Valid @RequestBody ChatRequest body, HttpServletRequest req) {
        Principal p = auth.principal(req);
        String requestId = (String) req.getAttribute(RequestIdFilter.ATTR);
        String question = body.cleanQuestion();
        if (question.length() < 2) {
            throw new ApiException(422, "question is empty");
        }
        String modelId = body.model() == null ? models.defaultModel() : body.model();
        if (!models.has(modelId)) {
            throw new ApiException(422, "unknown model " + modelId);
        }
        RateLimiter.Decision d = limiter.check(p.subject());
        if (!d.allowed()) {
            audit.record(new AuditEvent(requestId, p.subject(), p.email(), p.role().id(), modelId, question, "rate_limited"));
            throw new ApiException(429, "rate limit exceeded",
                    Map.of("Retry-After", String.valueOf((int) d.retryAfterSeconds() + 1)));
        }
        Conversation conv;
        if (body.conversationId() != null) {
            conv = conversations.get(body.conversationId().toString(), p.subject());
            if (conv == null) {
                throw new ApiException(404, "conversation not found or expired");
            }
            conv.model = modelId; // model choice is per conversation; switching is allowed
        } else {
            conv = conversations.create(p.subject(), modelId, question);
        }
        StreamingResponseBody stream = (OutputStream out) -> {
            MDC.put("request_id", requestId);
            MDC.put("user", p.subject());
            try {
                chat.ask(p, question, modelId, conv, requestId, (event, data) -> {
                    try {
                        String frame = "event: " + event + "\ndata: " + json.writeValueAsString(data) + "\n\n";
                        out.write(frame.getBytes(StandardCharsets.UTF_8));
                        out.flush();
                    } catch (java.io.IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                });
            } finally {
                MDC.clear();
            }
        };
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
                .header("X-Accel-Buffering", "no").header("Cache-Control", "no-store").body(stream);
    }

    private Map<String, Object> summary(Conversation c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id);
        m.put("title", c.title);
        m.put("model", c.model);
        m.put("updated_at", c.updatedAt);
        m.put("expires_at", c.updatedAt + conversations.ttlSeconds());
        m.put("turns", c.snapshot().size());
        return m;
    }

    @GetMapping("/conversations")
    List<Map<String, Object>> list(HttpServletRequest req) {
        Principal p = auth.principal(req);
        return conversations.listFor(p.subject()).stream().map(this::summary).toList();
    }

    @GetMapping("/conversations/{id}")
    Map<String, Object> get(@PathVariable String id, HttpServletRequest req) {
        Principal p = auth.principal(req);
        Conversation c = conversations.get(id, p.subject());
        if (c == null) {
            throw new ApiException(404, "conversation not found or expired");
        }
        Map<String, Object> m = summary(c);
        m.put("history", c.snapshot().stream().map(t -> {
            Map<String, Object> h = new LinkedHashMap<>();
            h.put("question", t.question);
            h.put("sql", t.sql);
            h.put("answer", t.answer.toString());
            h.put("columns", t.columns);
            h.put("rows", t.rows);
            h.put("truncated", t.truncated);
            h.put("error", t.error);
            h.put("created_at", t.createdAt);
            return h;
        }).toList());
        return m;
    }

    @DeleteMapping("/conversations/{id}")
    ResponseEntity<Void> delete(@PathVariable String id, HttpServletRequest req) {
        Principal p = auth.principal(req);
        if (!conversations.delete(id, p.subject())) {
            throw new ApiException(404, "conversation not found or expired");
        }
        return ResponseEntity.noContent().build();
    }
}
