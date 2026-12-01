from __future__ import annotations

from app.config import Settings
from app.datasource.base import DataSource


def build_data_source(settings: Settings) -> DataSource:
    if settings.data_source == "fabric":
        from app.datasource.fabric import FabricWarehouseSource

        return FabricWarehouseSource(settings)
    from app.datasource.local_sqlserver import LocalSqlServerSource

    return LocalSqlServerSource(settings)
