"""Runtime configuration. Every value comes from the environment; nothing secret is in code."""

from __future__ import annotations

from functools import lru_cache
from pathlib import Path
from typing import Literal

from pydantic import Field, SecretStr, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

Role = Literal["viewer", "analyst", "admin"]
ROLES: tuple[Role, ...] = ("viewer", "analyst", "admin")


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    app_env: Literal["development", "test", "production"] = "development"
    log_level: str = "INFO"

    # --- auth ------------------------------------------------------------------------
    auth_mode: Literal["auth0", "dev"] = "dev"
    auth0_domain: str = ""
    auth0_audience: str = ""
    roles_claim: str = "https://guarded-sql.jonoe.dev/roles"
    dev_jwt_secret: SecretStr = SecretStr("")
    dev_jwt_issuer: str = "guarded-sql-dev"
    max_token_age_seconds: int = 900  # reject tokens issued more than 15 min ago

    # --- data source -----------------------------------------------------------------
    data_source: Literal["local", "fabric"] = "local"
    mssql_host: str = "localhost"
    mssql_port: int = 1433
    mssql_database: str = "guarded_sql"
    local_viewer_password: SecretStr = SecretStr("")
    local_analyst_password: SecretStr = SecretStr("")
    local_admin_password: SecretStr = SecretStr("")

    fabric_sql_endpoint: str = ""  # e.g. xxxx.datawarehouse.fabric.microsoft.com
    fabric_database: str = ""
    fabric_tenant_id: str = ""
    # One Entra ID identity per role so warehouse grants/RLS apply per role.
    fabric_viewer_client_id: str = ""
    fabric_analyst_client_id: str = ""
    fabric_admin_client_id: str = ""
    # Optional client secrets. Leave empty to use managed / workload identity (preferred).
    fabric_viewer_client_secret: SecretStr = SecretStr("")
    fabric_analyst_client_secret: SecretStr = SecretStr("")
    fabric_admin_client_secret: SecretStr = SecretStr("")

    query_timeout_seconds: int = 15
    max_rows: int = Field(default=200, ge=1, le=5000)

    # --- LLM ---------------------------------------------------------------------------
    models_config: Path = Path(__file__).parent / "models.yaml"
    default_model: str = "claude-sonnet-5-5"
    summary_max_rows: int = 50

    # --- TTL / limits ------------------------------------------------------------------
    conversation_ttl_seconds: int = 60 * 60 * 24
    result_cache_ttl_seconds: int = 300
    rate_limit_per_minute: int = 20
    rate_limit_burst: int = 5

    # --- web ---------------------------------------------------------------------------
    cors_origins: list[str] = ["http://localhost:3000"]

    # --- storage -----------------------------------------------------------------------
    audit_db_path: Path = Path("var/audit.db")
    regression_dir: Path = Path(__file__).resolve().parents[2] / "regression"

    @property
    def regression_reports_dir(self) -> Path:
        return self.regression_dir / "reports"

    @model_validator(mode="after")
    def _safety_checks(self) -> Settings:
        if self.app_env == "production" and self.auth_mode == "dev":
            raise ValueError("AUTH_MODE=dev is not allowed when APP_ENV=production")
        if self.auth_mode == "dev" and len(self.dev_jwt_secret.get_secret_value()) < 32:
            raise ValueError("DEV_JWT_SECRET must be at least 32 characters in dev auth mode")
        if self.auth_mode == "auth0" and not (self.auth0_domain and self.auth0_audience):
            raise ValueError("AUTH0_DOMAIN and AUTH0_AUDIENCE are required in auth0 mode")
        return self


@lru_cache
def get_settings() -> Settings:
    return Settings()
