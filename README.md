# Guarded SQL

**Ask questions about vendor data in plain English, and get back SQL, a result table and a streamed answer.**

A public, open-source demo of production-grade AI engineering by JONOE Technologies Ltd:
natural-language-to-SQL over Microsoft Fabric, with token streaming, Auth0 sign-in, role-based
access enforced in the API *and* the warehouse, a selectable model per conversation, a result-based
regression suite that gates CI, and OWASP-aligned security controls.

There are **two interchangeable backends**, one in **Python (FastAPI)** and one in **Java (Spring Boot)**,
behind one front end. A switch in the header picks which one answers. Both implement the same HTTP
contract and the same security rules, checked by shared contract fixtures that run in both test suites.

All data is synthetic and generated in this repo from a fixed seed (`data/generate.py`).
No client code, data, schemas or names are used.

**See how it works:** [jonoe.co.uk/open-source/guarded-sql](https://jonoe.co.uk/open-source/guarded-sql/)
opens with an interactive walk-through. Pick a question and watch where it passes or gets stopped.
The rest of the page covers the design choices and the code behind each step.

![Analyst asking a question: generated SQL, results table and streamed summary, then a request for invoice amounts, which the analyst role cannot see, is declined](docs/img/chat-light.png)

<details>
<summary>More screens: Java backend, sign-in, start screen, dark theme, admin, mobile</summary>

| | |
|---|---|
| ![Same question answered by the Java backend](docs/img/chat-java.png) | ![Sign-in](docs/img/login-light.png) |
| ![Start screen](docs/img/start-light.png) | |
| ![Chat, dark theme](docs/img/chat-dark.png) | ![Mobile](docs/img/mobile-chat.png) |
| ![Admin audit log, dark theme](docs/img/admin-dark.png) | |

</details>

---

## Contents

- [Architecture](#architecture)
- [Two backends, one contract](#two-backends-one-contract)
- [Run it locally](#run-it-locally)
- [How a question is answered](#how-a-question-is-answered)
- [Roles and access control](#roles-and-access-control)
- [Security controls](#security-controls)
- [Model selection](#model-selection)
- [Regression testing](#regression-testing)
- [Repository layout](#repository-layout)
- [Deployment and cost](#deployment-and-cost)

## Architecture

```mermaid
flowchart LR
    subgraph Browser
        UI["Next.js chat UI<br/>(no tokens in JS)"]
    end
    subgraph Vercel["Vercel: Next.js"]
        BFF["BFF route handlers<br/>session cookie → access token<br/>X-Request-ID · origin check · path allowlist"]
    end
    subgraph ACA["Azure Container Apps"]
        subgraph PY["Python API · FastAPI"]
            AUTH["JWT verify (Auth0 JWKS)<br/>role → policy"]
            RL["Rate limit · Pydantic validation"]
            ENG["Engine<br/>NL → SQL → guard → run → summarise"]
            GUARD["SQL guard (sqlglot, tsql)<br/>SELECT only · allowlists · TOP N"]
            LLM["Provider registry<br/>Claude Sonnet / Haiku / Opus"]
            TTL["TTL stores<br/>conversations · results"]
            AUD[("Audit log<br/>append-only")]
        end
        subgraph JV["Java API · Spring Boot"]
            JAPI["Same contract and rules<br/>Nimbus JWT · JSqlParser guard<br/>Anthropic Java SDK · JDBC"]
        end
    end
    subgraph Fabric["Microsoft Fabric"]
        WH[("Warehouse (T-SQL)<br/>GRANTs per role · RLS")]
        OL[("OneLake / Lakehouse<br/>Parquet staging")]
    end
    A0["Auth0 (OIDC)"]
    ANT["Anthropic API"]

    UI -- "fetch / SSE" --> BFF
    BFF -- "Bearer token + X-Request-ID<br/>(backend chosen by the user)" --> AUTH
    BFF -.-> JAPI
    JAPI -.-> WH
    JAPI -.-> ANT
    BFF <-. "login" .-> A0
    AUTH --> RL --> ENG
    ENG --> LLM --> ANT
    ENG --> GUARD
    GUARD -- "read-only identity per role<br/>ODBC 18 + Entra token" --> WH
    OL -- "COPY INTO" --> WH
    ENG --> TTL
    ENG --> AUD
```

- **Frontend**: Next.js 16 App Router, TypeScript, Tailwind v4, styled with the jonoe̸ brand system.
  - **Division:** Guarded SQL belongs to the **open-source division**. It carries the
    `jonoe̸ open source` lockup with the slash in `brand-open-source` orange (`web/public/brand/`), and
    orange is its only accent.
  - **Where orange appears:** the logo slash, bands, the progress bar and chart fills. It is never used
    for text or buttons, and never as thin lines on light backgrounds.
  - **Tokens and type:** brand colour tokens in light and dark themes (`web/app/globals.css`).
    Outfit, Inter and JetBrains Mono are self-hosted, so the strict CSP holds.
  - **Icons:** monoline, as the brand book specifies. The browser only talks to
  same-origin BFF route handlers, which attach the user's access token server-side and stream SSE
  straight through.
- **APIs**: two implementations of one contract.
  - `api/`: FastAPI on Python 3.12, async.
  - `api-java/`: Spring Boot 3.5 on Java 21 with virtual threads.

  Both stream Server-Sent Events: `meta` → `sql` → `rows` → `token`… → `done` (or `error`).
- **Data**: Microsoft Fabric Warehouse queried in T-SQL over pyodbc + ODBC Driver 18, signed in with
  Entra ID tokens (managed identity or service principal, no passwords in connection strings).
  Locally and in CI a SQL Server 2022 container stands in, behind the same `DataSource` interface
  (`FabricWarehouseSource` / `LocalSqlServerSource`), running the same DDL and security scripts.
- **Observability**: JSON logs on both hops share one `X-Request-ID`, minted by the BFF, validated
  by the API, returned in response headers, shown in the UI and stored in the audit log.

## Run it locally

Requirements: Docker. An Anthropic API key is needed to answer questions. Everything else runs without one.

```bash
cp .env.example .env          # set ANTHROPIC_API_KEY; change the local passwords if you like
docker compose up --build
```

Open <http://localhost:3000> and pick a role. Compose starts SQL Server, seeds it (schema, about 6,200
synthetic rows, roles, column grants, RLS and one read-only login per role), then starts the API on
`:8000`, the Java API on `:8080` and the web app on `:3000`. Use the **Python | Java** switch in the
header to choose which backend answers.

<details>
<summary>Without Docker (for development)</summary>

```bash
# API (needs ODBC Driver 18 and a SQL Server; `docker compose up mssql seed` provides one)
cd api && python -m venv .venv && . .venv/bin/activate && pip install -e ".[dev]"
cp ../.env .env && uvicorn app.asgi:app --reload

# Java API (Java 21; same .env values)
cd api-java && set -a && . ../.env && set +a && ./gradlew bootRun        # :8080

# Web (set one or both backend URLs)
cd web && npm ci && API_URL_PYTHON=http://localhost:8000 API_URL_JAVA=http://localhost:8080 \
  AUTH_MODE=dev DEV_JWT_SECRET=... npm run dev
```
</details>

Checks (the same ones CI runs):

```bash
cd api && ruff check . ../data && ruff format --check . ../data && mypy app && pytest -q
cd api-java && ./gradlew test
cd web && npm run lint && npm run typecheck && npm test && npm run build
```

## Two backends, one contract

The front end doesn't know or care which language answers. The BFF stores the user's choice in an
httpOnly cookie, forwards each request to `API_URL_PYTHON` or `API_URL_JAVA`, and stamps the response
with `X-Backend`. Each answer in the UI is labelled with the API that served it. Switching starts a fresh
conversation, because each backend keeps its own conversations and audit log.

| Concern | Python (`api/`) | Java (`api-java/`) |
|---|---|---|
| Web framework | FastAPI, async | Spring Boot 3.5 (MVC on virtual threads) |
| Streaming | `StreamingResponse` (SSE) | `StreamingResponseBody` (SSE) |
| Validation | Pydantic v2 | Jakarta Bean Validation; unknown fields rejected |
| Auth | PyJWT + Auth0 JWKS | Nimbus JOSE + JWT + Auth0 JWKS |
| SQL guard | sqlglot (`tsql`) | JSqlParser 5 (square-bracket T-SQL) |
| LLM | `anthropic` Python SDK | `anthropic-java` SDK |
| Warehouse | pyodbc + ODBC Driver 18 | Microsoft JDBC driver 13 |
| Entra ID tokens | `azure-identity` (Python) | `azure-identity` (Java) |
| Audit log | SQLite (append-only triggers) | SQLite via `sqlite-jdbc` (same schema) |
| Logs | JSON, request ID | Logstash JSON, request ID in MDC |

**What keeps them equivalent:**

- **Same HTTP contract:** routes, JSON field names, SSE event names, error codes and status codes
  (validation errors are `422` in both).
- **[`contracts/guard-cases.json`](contracts/guard-cases.json):** 49 SQL guard cases (allowed queries,
  DDL, injection attempts, role and column violations, row caps). Both test suites run every case and
  must return the same outcome and error code.
- **One model registry:** the Java build bundles [`api/app/models.yaml`](api/app/models.yaml), so both
  offer the same models, effort settings and pricing.
- **Same prompts:** a Java test checks its prompt text line by line against `api/app/llm/prompts.py`.
- **Same catalog:** both test suites check their schema catalog against `data/sql/01_schema.sql`.
- **Same database and security:** both use one read-only identity per role against the same warehouse,
  grants and row-level security.
- **Same golden set:** `gs-regress run --backend-url …` grades either backend over HTTP (see below).

**Known differences**, all deliberate:

- The Java guard allows a fixed list of SQL functions. The Python guard accepts any function sqlglot
  recognises and checks unrecognised ones against its own list. Java is the stricter of the two.
- Java leaves the table aliases in the executed SQL as the model wrote them; Python's guard rewrites
  the query with fully qualified columns. The rows returned are the same.
- CORS origins: Python reads `CORS_ORIGINS` (a JSON list), Java reads `CORS_ORIGINS_CSV`
  (comma-separated). The BFF calls both server to server, so neither matters for the UI.

## How a question is answered

1. **Validate and authorise.** The BFF checks the origin and path allowlist, then forwards the
   question with the user's token. The API verifies the token, resolves the role, applies the
   per-user rate limit and validates the body (Pydantic, `extra="forbid"`, length limits).
2. **Generate SQL.** The selected model gets a system prompt containing *only the schema the role may
   read*: table and column names, types, descriptions and allowed enum values. It never sees table data.
   It replies through **structured outputs** (`{answerable, sql, explanation}`). Conversation history
   carries earlier questions and their SQL, so follow-ups work.
3. **Guard.** `api/app/sql_guard.py` parses the SQL with sqlglot (`tsql`) and rejects anything that is
   not a single read query, touches a table or column outside the role's allowlist, or uses
   disallowed functions. It then forces a `TOP N` cap. If the model's SQL fails to parse or references
   an unknown column, the error goes back to the model for **one repair attempt**.
4. **Execute** as the role's own read-only warehouse identity, with a query timeout, behind a TTL
   result cache keyed by *(role, SQL)*.
5. **Summarise.** A second, low-effort call streams a two-to-four-sentence answer over the first 50
   rows. The rows are wrapped in `<result>` tags as data, with instructions never to follow text found inside them.
6. **Audit.** Question, generated and executed SQL, user, role, model (and fallback model, if one
   served), outcome, row count, latency, tokens and cost are written to an append-only log.

## Roles and access control

| Role | Can query | Admin pages |
|---|---|---|
| `viewer` | `vendors`, `projects` | no |
| `analyst` | all five tables, except `invoices.amount_gbp`, `tax_gbp`, `total_gbp` | no |
| `admin` | everything | audit log and regression dashboard |

Enforced in three independent places:

1. **API policy** (`api/app/rbac.py`): the source of truth. It drives both the schema shown to the
   model and the guard's table/column allowlists. `SELECT *` expands to permitted columns only.
2. **SQL guard**: refuses any statement that resolves to a non-permitted table or column, including
   inside subqueries, CTEs, `WHERE` clauses and joins.
3. **Warehouse** (`data/sql/02_security.sql`): one read-only identity per role, object and column
   `GRANT`s that mirror the policy, and **row-level security** that hides confidential projects from
   everyone but `query_admin`. A statement that somehow passed the guard still could not read more
   than the role allows. The integration tests check this against a real SQL Server.

> Building this surfaced a real SQL Server/Fabric quirk: with column-level grants, a bare
> `SELECT COUNT(*) FROM invoices` needs `SELECT` on *every* column, so it fails for analysts. The guard
> rewrites `COUNT(*)` to `COUNT(<primary key>)` in single-table scopes, which has the same meaning
> because primary keys are NOT NULL.

## Security controls

Mapped to the OWASP Top 10 for LLM Applications (2025) and the OWASP Top 10:

| Risk | Control | Where |
|---|---|---|
| **LLM01 Prompt injection** | The SQL prompt holds schema metadata only (no data). The question is marked untrusted. Result rows reach the summariser as tagged data, and the summariser has no tools. Whatever the model writes, the guard and the warehouse permissions decide what runs. | `llm/prompts.py`, `sql_guard.py` |
| **LLM02 Sensitive information disclosure** | The model only sees the schema the role may read. Financial columns are filtered from the prompt, guard and warehouse. Result cache is scoped per role. Conversations are scoped per user. | `rbac.py`, `store.py` |
| **LLM05 Improper output handling** / **A03 Injection** | Model SQL is parsed to an AST. Only one SELECT is allowed. DML, DDL, `EXEC`, `SELECT INTO`, temp tables, variables, `@@globals`, `OPENROWSET`/`OPENQUERY`, system catalogs and cross-database names are refused. Functions are allowlisted. `TOP N` is forced. | `sql_guard.py` (40+ tests) |
| **LLM06 Excessive agency** | No tools and no write paths. Warehouse identities hold `SELECT` only. Connections use `ApplicationIntent=ReadOnly`. | `datasource/` |
| **LLM10 Unbounded consumption** | Per-user token-bucket rate limit (429 + `Retry-After`), question length limit, query timeout, row cap, summary row cap, result cache, prompt caching. | `ratelimit.py`, `config.py` |
| **A01 Broken access control** | Roles are checked in the API on every request, not just in the UI. Admin endpoints require `admin`. Users can only see their own conversations. The BFF only forwards an allowlist of paths and methods. | `auth.py`, `routes/`, `web/lib/proxy-rules.ts` |
| **A02 Cryptographic failures** / **A07 Auth failures** | RS256 signatures checked against the JWKS, plus issuer, audience, expiry and a maximum token age (short-lived tokens). `alg=none` is rejected. Dev-mode HS256 tokens are refused in production. Tokens live in httpOnly cookies on the server and never reach browser JS. | `auth.py`, `web/lib/session.ts` |
| **A04 Insecure design** / CSRF | State-changing BFF calls require a same-origin `Origin`. Dev-login cookie is `SameSite=Strict`. | `web/app/api/` |
| **A05 Security misconfiguration** | Security headers on both tiers (CSP, `X-Frame-Options: DENY`, `nosniff`, Referrer-Policy, Permissions-Policy, COOP, HSTS in production). Strict CORS allowlist. API docs turned off in production. Containers run as non-root. | `middleware.py`, `web/next.config.ts` |
| **A08 Integrity** / secrets | Secrets come from environment variables or the host's secret store only. Fabric uses managed identity (no secret at all). Startup refuses insecure combinations. | `config.py`, `.env.example` |
| **A09 Logging and monitoring** | Structured JSON logs carry a validated request ID across BFF and API. The append-only audit log (SQLite triggers block UPDATE/DELETE) has an admin viewer. Validation errors don't echo raw input. | `observability.py`, `audit.py` |

**TTL controls**: conversations expire `CONVERSATION_TTL_SECONDS` (default 24h) after their last
activity. Cached results expire after `RESULT_CACHE_TTL_SECONDS` (default 5 min). A background
janitor purges expired entries every minute. Dev tokens last 15 minutes. Auth0 access tokens are set to
10 minutes and refreshed by the BFF. The API rejects any token older than `MAX_TOKEN_AGE_SECONDS`.

## Model selection

Models are registered in [`api/app/models.yaml`](api/app/models.yaml) with their effort settings
and pricing. The UI's picker applies per conversation, and you can switch mid-conversation.

| Model | Role in the demo |
|---|---|
| **Claude Sonnet 5.5** (default) | Balanced quality, speed and cost |
| Claude Haiku 5.5 | Fastest and cheapest, for simple lookups |
| Claude Opus 5.5 | Most capable, for complex multi-join questions |

Providers sit behind `LLMProvider` (`generate_sql`, `stream_summary`) and a factory registry, so
adding another vendor means one class and one YAML entry. Sonnet and Opus calls turn on the
API's **server-side refusal fallback** (`fallbacks: "default"`): if a safety classifier declines, the
request is re-run on a fallback model within the same call. The audit log and UI then show which model
actually served it.

## Regression testing

A golden set of **40 questions** ([`regression/golden.yaml`](regression/golden.yaml)) covers
lookups, aggregates, joins, date logic, rankings, per-role permissions and prompt-injection
attempts. Each case has an **expected result set** (`regression/expected/*.json`), and grading compares
**results, not SQL text**:

- column names and column order are ignored; extra helper columns are allowed
- row order is ignored unless the case says `ordered: true`
- numbers are compared after rounding to 2 decimal places
- `expect_refusal` cases pass only if no rows come back (the model declined, or the guard or warehouse blocked it)

```bash
cd api
gs-regress run --models all --min-pass-rate 0.85     # per-model report; exit 1 below threshold
gs-regress run --models claude-haiku-5-5 --cases v01_vendor_count,s04_injection_drop
gs-regress run --backend-url http://localhost:8080 --backend-name java   # grade the Java API over HTTP
gs-regress check-expected                             # fixtures still match reference SQL (no LLM)
gs-regress refresh-expected                           # regenerate fixtures after changing the seed
```

Each run writes `regression/reports/latest.{json,md}` (also shown in the admin dashboard) with each
model's **pass rate, p50/p95 latency, total cost and cost per question**, plus every failure and its reason.

**CI**: the `api` job runs lint, `mypy --strict`, unit tests, SQL Server integration tests and
`check-expected` on every push. The `regression` job runs the golden set against every registered
model on **both backends** (Python in-process, Java over HTTP) with the `ANTHROPIC_API_KEY`
repository secret, and **fails below the threshold** (repository
variable `REGRESSION_MIN_PASS_RATE`, default 0.85). It posts the Markdown report as the job summary
and uploads the JSON as an artifact.

### Latest results

<!-- regression-results:start -->
_No live run has been recorded yet. Add the `ANTHROPIC_API_KEY` secret and run CI (or
`gs-regress run`). The table from `regression/reports/latest.md` goes here._
<!-- regression-results:end -->

## Repository layout

```
api/                FastAPI service
  app/sql_guard.py    sqlglot T-SQL guard
  app/rbac.py         role → table/column policy
  app/engine.py       NL → SQL → guard → execute → summarise pipeline
  app/llm/            provider abstraction, Anthropic provider, prompts, model registry
  app/datasource/     DataSource interface; Fabric and local SQL Server implementations
  app/regression/     golden set runner, result comparison, gs-regress CLI
  tests/              unit, API and SQL Server integration tests
api-java/           Spring Boot service with the same contract (guard, engine, providers, auth, audit)
contracts/          guard-cases.json, run by both backends' test suites
web/                Next.js app + BFF (route handlers, Auth0 / dev sign-in, backend switch, proxy)
data/               seeded synthetic data generator, T-SQL schema and security scripts
fabric/             Fabric provisioning + load script, principal mapping, capacity pause/resume
regression/         golden.yaml, expected result sets, reports
docs/               Auth0 and deployment guides
```

## Deployment and cost

- **Web** → Vercel. **APIs** → Azure Container Apps, one container app per backend, sharing the same
  user-assigned managed identities (one per role).
  **Data** → Fabric Warehouse. See [docs/deploy.md](docs/deploy.md), [docs/auth0.md](docs/auth0.md)
  and [fabric/README.md](fabric/README.md).
- **Live demo logins**: one read-only Auth0 account per role (see docs/auth0.md §4).
- **Pause Fabric when idle**: `./fabric/capacity.sh pause|resume|status`. The
  [Fabric capacity workflow](.github/workflows/fabric-capacity.yml) also pauses it nightly and
  offers manual buttons. Compute billing stops while the capacity is suspended.

---

MIT licensed · © JONOE Technologies Ltd · the brand mark is "jonoe̸" (lowercase, struck-through e̸)
