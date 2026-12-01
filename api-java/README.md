# jonoe̸ Query: Java API

A Spring Boot 3.5 / Java 21 implementation of the same HTTP contract as the Python API in `../api`.
The web app can switch between the two. See the root README, section "Two backends, one contract".

```bash
set -a && . ../.env && set +a     # same environment variables as the Python API
./gradlew bootRun                 # http://localhost:8080
./gradlew test                    # unit, API, shared guard contract and SQL Server integration tests
./gradlew bootTestRun             # local smoke run with a scripted model (no API key needed)
```

| Package | What it does |
|---|---|
| `sql` | `SqlGuard`: JSqlParser-based guard; must pass `../contracts/guard-cases.json` |
| `catalog` | schema catalog and role policies (mirror `api/app/catalog.py` and `rbac.py`) |
| `llm` | `AnthropicProvider` (official Java SDK), prompts, the shared model registry |
| `engine` | NL → SQL → guard → execute → summarise, with one repair attempt |
| `datasource` | `LocalSqlServerSource` and `FabricWarehouseSource` (Entra ID access tokens) |
| `security` | Auth0 / dev JWT verification, rate limiter |
| `store`, `audit` | TTL stores for conversations and results; append-only SQLite audit log |
| `web` | controllers (same routes and JSON as FastAPI), request-ID and security-header filter |
