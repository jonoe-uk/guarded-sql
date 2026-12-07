package dev.jonoe.guardedsql.llm;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.helpers.BetaMessageAccumulator;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaFallbacksParam;
import com.anthropic.models.beta.messages.BetaJsonOutputFormat;
import com.anthropic.models.beta.messages.BetaMessage;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaRawMessageStreamEvent;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaTextBlockParam;
import com.anthropic.models.beta.messages.BetaUsage;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** Claude models through the official Anthropic Java SDK. Mirrors api/app/llm/anthropic_provider.py. */
public class AnthropicProvider implements LlmProvider {
    static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ModelConfig config;
    private volatile AnthropicClient client;

    public AnthropicProvider(ModelConfig config) {
        this.config = config;
    }

    private AnthropicClient client() {
        if (client == null) {
            synchronized (this) {
                if (client == null) {
                    // Reads ANTHROPIC_API_KEY from the environment; retries 429/5xx twice by default.
                    client = AnthropicOkHttpClient.builder().fromEnv().timeout(Duration.ofSeconds(60)).maxRetries(2).build();
                }
            }
        }
        return client;
    }

    /** On a safety-classifier refusal, the API re-runs the request on a fallback model in the same call. */
    private MessageCreateParams.Builder base(long maxTokens) {
        MessageCreateParams.Builder b = MessageCreateParams.builder().model(config.model()).maxTokens(maxTokens);
        if (config.serverFallbacks()) {
            b.addBeta(FALLBACK_BETA).fallbacks(BetaFallbacksParam.ofDefault());
        }
        return b;
    }

    @Override
    public SqlResult generateSql(String question, String systemPrompt, List<HistoryTurn> history) {
        BetaJsonOutputFormat.Schema.Builder schema = BetaJsonOutputFormat.Schema.builder();
        Prompts.SQL_OUTPUT_SCHEMA.forEach((k, v) -> schema.putAdditionalProperty(k, JsonValue.from(v)));
        MessageCreateParams.Builder b = base(16000L)
                .systemOfBetaTextBlockParams(List.of(BetaTextBlockParam.builder().text(systemPrompt)
                        .cacheControl(BetaCacheControlEphemeral.builder().build()).build()))
                .outputConfig(BetaOutputConfig.builder()
                        .effort(BetaOutputConfig.Effort.of(config.sqlEffort()))
                        .format(BetaJsonOutputFormat.builder().schema(schema.build()).build())
                        .build());
        List<HistoryTurn> recent = history.subList(Math.max(0, history.size() - 6), history.size());
        for (HistoryTurn t : recent) {
            b.addUserMessage(t.question());
            b.addAssistantMessage(json(Map.of("answerable", t.sql() != null, "sql", t.sql() == null ? "" : t.sql(),
                    "explanation", "")));
        }
        b.addUserMessage(question);

        BetaMessage response = call(() -> client().beta().messages().create(b.build()));
        Usage usage = usage(response.usage(), response.model().asString());
        BetaStopReason stop = response.stopReason().orElse(null);
        if (BetaStopReason.REFUSAL.equals(stop)) {
            throw new ProviderException("llm_refused", "the model declined this request", null);
        }
        if (BetaStopReason.MAX_TOKENS.equals(stop)) {
            throw new ProviderException("llm_truncated", "the model ran out of output tokens", null);
        }
        String text = response.content().stream().flatMap(c -> c.text().stream()).map(t -> t.text())
                .collect(Collectors.joining());
        try {
            Map<?, ?> m = JSON.readValue(text, Map.class);
            return new SqlResult(new SqlDraft(Boolean.TRUE.equals(m.get("answerable")),
                    String.valueOf(m.get("sql") == null ? "" : m.get("sql")),
                    String.valueOf(m.get("explanation") == null ? "" : m.get("explanation"))), usage);
        } catch (Exception e) {
            throw new ProviderException("llm_bad_output", "the model returned malformed output", e);
        }
    }

    @Override
    public Usage streamSummary(String question, String sql, List<String> columns, List<List<Object>> rows,
                               boolean truncated, Consumer<String> onText) {
        MessageCreateParams params = base(4000L)
                .system(Prompts.SUMMARY_SYSTEM_PROMPT)
                .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.of(config.summaryEffort())).build())
                .addUserMessage(Prompts.summaryUserMessage(question, sql, columns, rows, truncated))
                .build();
        BetaMessageAccumulator acc = BetaMessageAccumulator.create();
        call(() -> {
            try (StreamResponse<BetaRawMessageStreamEvent> stream = client().beta().messages().createStreaming(params)) {
                stream.stream().forEach(ev -> {
                    acc.accumulate(ev);
                    ev.contentBlockDelta().flatMap(d -> d.delta().text()).ifPresent(t -> onText.accept(t.text()));
                });
            }
            return null;
        });
        BetaMessage last = acc.message();
        if (BetaStopReason.REFUSAL.equals(last.stopReason().orElse(null))) {
            onText.accept("\n\n_(The model declined to summarise this result.)_");
        }
        return usage(last.usage(), last.model().asString());
    }

    private interface Call<T> {
        T run();
    }

    private static <T> T call(Call<T> c) {
        try {
            return c.run();
        } catch (RateLimitException e) {
            throw new ProviderException("llm_rate_limited", "the model provider is rate limiting; retry shortly", e);
        } catch (AnthropicServiceException e) {
            throw new ProviderException("llm_error", "model provider error (" + e.statusCode() + ")", e);
        } catch (AnthropicIoException e) {
            throw new ProviderException("llm_unavailable", "could not reach the model provider", e);
        }
    }

    private static Usage usage(BetaUsage u, String servedBy) {
        return new Usage(u.inputTokens(), u.outputTokens(), u.cacheReadInputTokens().orElse(0L),
                u.cacheCreationInputTokens().orElse(0L), servedBy);
    }

    private static String json(Object o) {
        try {
            return JSON.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
