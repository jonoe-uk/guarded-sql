package dev.jonoe.guardedsql.datasource;

import com.azure.core.credential.AccessToken;
import com.azure.core.credential.TokenCredential;
import com.azure.core.credential.TokenRequestContext;
import com.azure.identity.ClientSecretCredentialBuilder;
import com.azure.identity.DefaultAzureCredentialBuilder;
import com.azure.identity.ManagedIdentityCredentialBuilder;
import com.microsoft.sqlserver.jdbc.SQLServerDataSource;
import dev.jonoe.guardedsql.catalog.Role;
import dev.jonoe.guardedsql.config.AppProperties;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.Map;

/**
 * Microsoft Fabric Warehouse (or Lakehouse SQL analytics endpoint) over the Microsoft JDBC driver,
 * authenticated with an Entra ID access token: no password in any connection string. Each role uses
 * its own read-only identity so the warehouse's GRANTs and row-level security apply per role.
 */
public class FabricWarehouseSource extends JdbcSource {
    private static final String SCOPE = "https://database.windows.net/.default";
    private final AppProperties p;
    private final Map<Role, TokenCredential> credentials = new EnumMap<>(Role.class);
    private final Map<Role, AccessToken> tokens = new EnumMap<>(Role.class);

    public FabricWarehouseSource(AppProperties p) {
        super(p.queryTimeoutSeconds());
        if (p.fabricSqlEndpoint().isBlank() || p.fabricDatabase().isBlank()) {
            throw new IllegalStateException("FABRIC_SQL_ENDPOINT and FABRIC_DATABASE are required");
        }
        this.p = p;
        credentials.put(Role.VIEWER, credential(p.fabricViewerClientId(), p.fabricViewerClientSecret()));
        credentials.put(Role.ANALYST, credential(p.fabricAnalystClientId(), p.fabricAnalystClientSecret()));
        credentials.put(Role.ADMIN, credential(p.fabricAdminClientId(), p.fabricAdminClientSecret()));
    }

    private TokenCredential credential(String clientId, String secret) {
        if (!clientId.isBlank() && !secret.isBlank()) {
            return new ClientSecretCredentialBuilder().tenantId(p.fabricTenantId()).clientId(clientId)
                    .clientSecret(secret).build();
        }
        if (!clientId.isBlank()) {
            return new ManagedIdentityCredentialBuilder().clientId(clientId).build(); // user-assigned MI
        }
        return new DefaultAzureCredentialBuilder().build();
    }

    @Override
    public String name() {
        return "fabric-warehouse";
    }

    private synchronized String token(Role role) {
        AccessToken t = tokens.get(role);
        if (t == null || t.getExpiresAt().isBefore(OffsetDateTime.now().plusMinutes(5))) {
            t = credentials.get(role).getTokenSync(new TokenRequestContext().addScopes(SCOPE));
            tokens.put(role, t);
        }
        return t.getToken();
    }

    @Override
    protected Connection connect(Role role) throws SQLException {
        SQLServerDataSource ds = new SQLServerDataSource();
        ds.setServerName(p.fabricSqlEndpoint());
        ds.setPortNumber(1433);
        ds.setDatabaseName(p.fabricDatabase());
        ds.setEncrypt("true");
        ds.setTrustServerCertificate(false);
        ds.setApplicationIntent("ReadOnly");
        ds.setLoginTimeout(15);
        ds.setAccessToken(token(role));
        return ds.getConnection();
    }
}
