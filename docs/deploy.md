# Deployment

| Component | Target | Notes |
|---|---|---|
| Web (Next.js + BFF) | Vercel | `web/` as the project root |
| API (FastAPI) | Azure Container Apps | image from `api/Dockerfile`, user-assigned managed identities for Fabric |
| Data | Microsoft Fabric Warehouse | see [fabric/README.md](../fabric/README.md) |
| Identity | Auth0 | see [auth0.md](auth0.md) |

## API on Azure Container Apps

```bash
RG=rg-guarded-sql; LOC=uksouth; ACR=guardedsqlacr; ENV=gs-env; APP=gs-api

az group create -n $RG -l $LOC
az acr create -g $RG -n $ACR --sku Basic
az acr build -r $ACR -t gs-api:$(git rev-parse --short HEAD) -f api/Dockerfile .

az containerapp env create -g $RG -n $ENV -l $LOC
# Persistent volume for the audit log (SQLite on Azure Files)
az storage account create -g $RG -n gsauditstore --sku Standard_LRS
az storage share-rm create -g $RG --storage-account gsauditstore -n audit
az containerapp env storage set -g $RG -n $ENV --storage-name audit \
  --azure-file-account-name gsauditstore --azure-file-share-name audit \
  --azure-file-account-key "$(az storage account keys list -g $RG -n gsauditstore --query [0].value -o tsv)" \
  --access-mode ReadWrite

VIEWER=$(az identity show -g $RG -n gs-viewer --query id -o tsv)
ANALYST=$(az identity show -g $RG -n gs-analyst --query id -o tsv)
ADMIN=$(az identity show -g $RG -n gs-admin --query id -o tsv)

az containerapp create -g $RG -n $APP --environment $ENV \
  --image $ACR.azurecr.io/gs-api:<tag> --registry-server $ACR.azurecr.io \
  --user-assigned $VIEWER $ANALYST $ADMIN \
  --ingress external --target-port 8000 \
  --min-replicas 1 --max-replicas 1 \
  --secrets anthropic-key=<from Key Vault> \
  --env-vars APP_ENV=production AUTH_MODE=auth0 \
     AUTH0_DOMAIN=<tenant>.eu.auth0.com AUTH0_AUDIENCE=https://api.guarded-sql.jonoe.dev \
     DATA_SOURCE=fabric FABRIC_SQL_ENDPOINT=<x>.datawarehouse.fabric.microsoft.com \
     FABRIC_DATABASE=gs_vendor_wh FABRIC_TENANT_ID=<tenant> \
     FABRIC_VIEWER_CLIENT_ID=<id> FABRIC_ANALYST_CLIENT_ID=<id> FABRIC_ADMIN_CLIENT_ID=<id> \
     ANTHROPIC_API_KEY=secretref:anthropic-key \
     CORS_ORIGINS='["https://<vercel-domain>"]' AUDIT_DB_PATH=/srv/api/var/audit.db
```

Mount the `audit` storage at `/srv/api/var` (the Portal's *Volumes* blade, or `az containerapp update --yaml`).
Use Key Vault references for `anthropic-key` in production instead of passing the value inline.

### Java API (second backend)

Same environment, same identities, same secret. Only the image and port differ:

```bash
az acr build -r $ACR -t gs-api-java:$(git rev-parse --short HEAD) -f api-java/Dockerfile .
az containerapp create -g $RG -n gs-api-java --environment $ENV \
  --image $ACR.azurecr.io/gs-api-java:<tag> --registry-server $ACR.azurecr.io \
  --user-assigned $VIEWER $ANALYST $ADMIN \
  --ingress external --target-port 8080 --min-replicas 1 --max-replicas 1 \
  --secrets anthropic-key=<from Key Vault> \
  --env-vars <the same variables as above> CORS_ORIGINS_CSV=https://<vercel-domain> \
     AUDIT_DB_PATH=/srv/api-java/var/audit-java.db
```

Mount a second Azure Files share at `/srv/api-java/var` for the Java audit log.

**Single replica is deliberate.** Conversations, the result cache and the rate limiter are in-process
TTL stores, which is correct for one replica and keeps the demo dependency-free. To scale out, back
`ConversationStore`, `TTLCache` and `RateLimiter` with Redis (Azure Cache for Redis); the
interfaces don't change.

In production the API turns off `/docs` and `/openapi.json` and adds HSTS.

## Web on Vercel

- Root directory: `web`
- Environment variables: `API_URL_PYTHON=https://<python-app-fqdn>`, `API_URL_JAVA=https://<java-app-fqdn>`,
  `DEFAULT_BACKEND=python` (a backend with no URL shows as unavailable in the switch), `APP_ENV=production`,
  `AUTH_MODE=auth0`, `AUTH0_*` (see auth0.md), `APP_BASE_URL=https://<domain>`
- The API's `CORS_ORIGINS` only matters for direct browser calls. The BFF calls the API server to
  server, so the browser never talks to the API origin.

## Cost controls

- Fabric: pause the capacity outside demo hours (`fabric/capacity.sh`, nightly workflow).
- Container Apps: one small replica (0.5 vCPU / 1 GiB), or scale to zero if a cold start is acceptable.
- LLM: per-user rate limit (`RATE_LIMIT_PER_MINUTE`), result cache, prompt caching on the schema
  prompt, low effort for summaries. The audit log records cost for each question.
