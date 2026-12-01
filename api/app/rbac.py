"""Role policies: which tables and columns each role may read.

This is the primary authorisation control. The warehouse grants and RLS in
data/sql/02_security.sql are the second layer behind it.
"""

from __future__ import annotations

from dataclasses import dataclass

from app.catalog import TABLES
from app.config import Role

FINANCIAL_INVOICE_COLUMNS = frozenset({"amount_gbp", "tax_gbp", "total_gbp"})


@dataclass(frozen=True)
class RolePolicy:
    role: Role
    # table -> allowed column names
    columns: dict[str, frozenset[str]]
    can_view_audit: bool = False
    can_view_regression: bool = False

    @property
    def tables(self) -> frozenset[str]:
        return frozenset(self.columns)

    def allows(self, table: str, column: str) -> bool:
        return column in self.columns.get(table, frozenset())


def _all(table: str) -> frozenset[str]:
    return frozenset(TABLES[table].column_names())


POLICIES: dict[Role, RolePolicy] = {
    "viewer": RolePolicy(
        "viewer",
        {"vendors": _all("vendors"), "projects": _all("projects")},
    ),
    "analyst": RolePolicy(
        "analyst",
        {
            "vendors": _all("vendors"),
            "projects": _all("projects"),
            "purchase_orders": _all("purchase_orders"),
            "deliveries": _all("deliveries"),
            "invoices": _all("invoices") - FINANCIAL_INVOICE_COLUMNS,
        },
    ),
    "admin": RolePolicy(
        "admin",
        {name: _all(name) for name in TABLES},
        can_view_audit=True,
        can_view_regression=True,
    ),
}

ROLE_RANK: dict[Role, int] = {"viewer": 0, "analyst": 1, "admin": 2}


def effective_role(roles: list[str]) -> Role | None:
    """Highest known role in the token, or None if the user has no application role."""
    known: list[Role] = [r for r in ("viewer", "analyst", "admin") if r in roles]
    if not known:
        return None
    return max(known, key=lambda r: ROLE_RANK[r])
