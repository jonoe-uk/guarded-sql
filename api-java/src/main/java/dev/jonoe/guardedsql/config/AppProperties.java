package dev.jonoe.guardedsql.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Runtime configuration, bound from the same environment variables as the Python API. */
@ConfigurationProperties(prefix = "gs")
public record AppProperties(
        String appEnv,
        String authMode,
        String auth0Domain,
        String auth0Audience,
        String rolesClaim,
        String devJwtSecret,
        String devJwtIssuer,
        long maxTokenAgeSeconds,
        String dataSource,
        String mssqlHost,
        int mssqlPort,
        String mssqlDatabase,
        String localViewerPassword,
        String localAnalystPassword,
        String localAdminPassword,
        String fabricSqlEndpoint,
        String fabricDatabase,
        String fabricTenantId,
        String fabricViewerClientId,
        String fabricAnalystClientId,
        String fabricAdminClientId,
        String fabricViewerClientSecret,
        String fabricAnalystClientSecret,
        String fabricAdminClientSecret,
        int queryTimeoutSeconds,
        int maxRows,
        String modelsConfig,
        String defaultModel,
        int summaryMaxRows,
        long conversationTtlSeconds,
        long resultCacheTtlSeconds,
        int rateLimitPerMinute,
        int rateLimitBurst,
        List<String> corsOrigins,
        String auditDbPath,
        String regressionDir) {

    public AppProperties {
        if ("production".equals(appEnv) && "dev".equals(authMode)) {
            throw new IllegalStateException("AUTH_MODE=dev is not allowed when APP_ENV=production");
        }
        if ("dev".equals(authMode) && (devJwtSecret == null || devJwtSecret.length() < 32)) {
            throw new IllegalStateException("DEV_JWT_SECRET must be at least 32 characters in dev auth mode");
        }
        if ("auth0".equals(authMode) && (isBlank(auth0Domain) || isBlank(auth0Audience))) {
            throw new IllegalStateException("AUTH0_DOMAIN and AUTH0_AUDIENCE are required in auth0 mode");
        }
        if (maxRows < 1 || maxRows > 5000) {
            throw new IllegalStateException("MAX_ROWS must be between 1 and 5000");
        }
    }

    public boolean production() {
        return "production".equals(appEnv);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
