package dev.jonoe.query.config;

import dev.jonoe.query.audit.AuditLog;
import dev.jonoe.query.datasource.FabricWarehouseSource;
import dev.jonoe.query.datasource.LocalSqlServerSource;
import dev.jonoe.query.datasource.QueryDataSource;
import dev.jonoe.query.datasource.QueryResult;
import dev.jonoe.query.engine.ChatService;
import dev.jonoe.query.engine.QueryEngine;
import dev.jonoe.query.llm.AnthropicProvider;
import dev.jonoe.query.llm.LlmProvider;
import dev.jonoe.query.llm.ModelConfig;
import dev.jonoe.query.llm.ModelRegistry;
import dev.jonoe.query.security.RateLimiter;
import dev.jonoe.query.security.TokenVerifier;
import dev.jonoe.query.store.ConversationStore;
import dev.jonoe.query.store.TtlCache;
import java.io.InputStream;
import java.util.Map;
import java.util.function.Function;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(AppProperties.class)
public class AppConfig implements WebMvcConfigurer {
    private final AppProperties props;

    public AppConfig(AppProperties props) {
        this.props = props;
    }

    @Bean
    QueryDataSource queryDataSource() {
        return "fabric".equals(props.dataSource()) ? new FabricWarehouseSource(props) : new LocalSqlServerSource(props);
    }

    @Bean
    Map<String, Function<ModelConfig, LlmProvider>> providerFactories() {
        return Map.of("anthropic", AnthropicProvider::new);
    }

    @Bean
    ModelRegistry modelRegistry(Map<String, Function<ModelConfig, LlmProvider>> providerFactories) throws Exception {
        try (InputStream in = new DefaultResourceLoader().getResource(props.modelsConfig()).getInputStream()) {
            return new ModelRegistry(ModelRegistry.parse(in), props.defaultModel(), providerFactories);
        }
    }

    @Bean
    ConversationStore conversationStore() {
        return new ConversationStore(props.conversationTtlSeconds());
    }

    @Bean
    TtlCache<QueryResult> resultCache() {
        return new TtlCache<>(props.resultCacheTtlSeconds(), 2000);
    }

    @Bean
    AuditLog auditLog() {
        return new AuditLog(props.auditDbPath());
    }

    @Bean
    QueryEngine queryEngine(QueryDataSource ds, ModelRegistry models, TtlCache<QueryResult> resultCache) {
        return new QueryEngine(ds, models, resultCache, props.maxRows(), props.summaryMaxRows());
    }

    @Bean
    ChatService chatService(QueryEngine engine, ConversationStore conversations, AuditLog audit) {
        return new ChatService(engine, conversations, audit);
    }

    @Bean
    TokenVerifier tokenVerifier() {
        return new TokenVerifier(props);
    }

    @Bean
    RateLimiter rateLimiter() {
        return new RateLimiter(props.rateLimitPerMinute(), props.rateLimitBurst());
    }

    @Bean
    Janitor janitor(ConversationStore conversations, TtlCache<QueryResult> resultCache) {
        return new Janitor(conversations, resultCache);
    }

    /** Purges expired conversations and cached results every minute. */
    public record Janitor(ConversationStore conversations, TtlCache<QueryResult> results) {
        @Scheduled(fixedDelay = 60_000)
        public void purge() {
            conversations.purgeExpired();
            results.purgeExpired();
        }
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOrigins(props.corsOrigins().toArray(String[]::new))
                .allowedMethods("GET", "POST", "DELETE")
                .allowedHeaders("Authorization", "Content-Type", "X-Request-ID")
                .exposedHeaders("X-Request-ID", "Retry-After")
                .allowCredentials(false)
                .maxAge(600);
    }
}
