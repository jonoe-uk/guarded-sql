"""Schema catalog: the only description of the warehouse the LLM ever sees.

It is hand-maintained metadata (names, types, meanings, allowed enum values), never
data sampled from the tables, which keeps prompt context free of attacker-controlled text.
It must match data/sql/01_schema.sql; tests/test_catalog.py checks that.
"""

from __future__ import annotations

from dataclasses import dataclass, field


@dataclass(frozen=True)
class Column:
    name: str
    type: str
    description: str
    values: tuple[str, ...] = ()


@dataclass(frozen=True)
class Table:
    name: str
    description: str
    columns: tuple[Column, ...]
    joins: tuple[str, ...] = field(default=())

    def column_names(self) -> list[str]:
        return [c.name for c in self.columns]


SCHEMA = "dbo"

TABLES: dict[str, Table] = {
    t.name: t
    for t in [
        Table(
            "vendors",
            "Suppliers the organisation buys from.",
            (
                Column("vendor_id", "INT", "Primary key"),
                Column("vendor_name", "VARCHAR(120)", "Supplier trading name"),
                Column(
                    "category",
                    "VARCHAR(40)",
                    "What the supplier provides",
                    (
                        "IT Services",
                        "Construction",
                        "Facilities",
                        "Logistics",
                        "Consulting",
                        "Software",
                        "Hardware",
                        "Marketing",
                        "Legal",
                        "Catering",
                    ),
                ),
                Column("country", "VARCHAR(60)", "Country of registration"),
                Column("region", "VARCHAR(20)", "Commercial region", ("UK", "EMEA", "Americas", "APAC")),
                Column("risk_rating", "VARCHAR(10)", "Supplier risk assessment", ("Low", "Medium", "High")),
                Column("onboarded_date", "DATE", "Date the supplier was approved"),
                Column("is_active", "BIT", "1 if the supplier can currently be used"),
            ),
        ),
        Table(
            "projects",
            "Internal projects that raise purchase orders.",
            (
                Column("project_id", "INT", "Primary key"),
                Column("project_code", "VARCHAR(12)", "Human-readable code, e.g. PRJ-0007"),
                Column("project_name", "VARCHAR(120)", "Project title"),
                Column("region", "VARCHAR(20)", "Delivery region", ("UK", "EMEA", "Americas", "APAC")),
                Column(
                    "department",
                    "VARCHAR(40)",
                    "Sponsoring department",
                    ("Operations", "Finance", "Technology", "Estates", "Marketing", "HR"),
                ),
                Column(
                    "status",
                    "VARCHAR(20)",
                    "Lifecycle status",
                    ("Planned", "Active", "On Hold", "Completed", "Cancelled"),
                ),
                Column("start_date", "DATE", "Project start"),
                Column("end_date", "DATE", "Project end; NULL while not finished"),
                Column("budget_gbp", "DECIMAL(18,2)", "Approved budget in GBP"),
                Column("is_confidential", "BIT", "1 for confidential projects"),
            ),
        ),
        Table(
            "purchase_orders",
            "Purchase orders raised against a vendor for a project.",
            (
                Column("po_id", "INT", "Primary key"),
                Column("po_number", "VARCHAR(16)", "e.g. PO-100001"),
                Column("vendor_id", "INT", "FK to vendors.vendor_id"),
                Column("project_id", "INT", "FK to projects.project_id"),
                Column("order_date", "DATE", "Date the PO was raised"),
                Column("status", "VARCHAR(20)", "PO status", ("Draft", "Approved", "Fulfilled", "Cancelled")),
                Column("total_amount_gbp", "DECIMAL(18,2)", "PO value in GBP"),
            ),
            ("purchase_orders.vendor_id = vendors.vendor_id", "purchase_orders.project_id = projects.project_id"),
        ),
        Table(
            "invoices",
            "Supplier invoices billed against purchase orders.",
            (
                Column("invoice_id", "INT", "Primary key"),
                Column("invoice_number", "VARCHAR(16)", "e.g. INV-200001"),
                Column("po_id", "INT", "FK to purchase_orders.po_id"),
                Column("vendor_id", "INT", "FK to vendors.vendor_id"),
                Column("invoice_date", "DATE", "Date issued"),
                Column("due_date", "DATE", "Payment due date"),
                Column("paid_date", "DATE", "Date paid; NULL if unpaid"),
                Column("status", "VARCHAR(20)", "Payment status", ("Open", "Paid", "Overdue", "Disputed")),
                Column("amount_gbp", "DECIMAL(18,2)", "Net amount in GBP (financial)"),
                Column("tax_gbp", "DECIMAL(18,2)", "VAT in GBP (financial)"),
                Column("total_gbp", "DECIMAL(18,2)", "Gross amount = amount_gbp + tax_gbp (financial)"),
            ),
            ("invoices.po_id = purchase_orders.po_id", "invoices.vendor_id = vendors.vendor_id"),
        ),
        Table(
            "deliveries",
            "Deliveries made against purchase orders.",
            (
                Column("delivery_id", "INT", "Primary key"),
                Column("po_id", "INT", "FK to purchase_orders.po_id"),
                Column("vendor_id", "INT", "FK to vendors.vendor_id"),
                Column("promised_date", "DATE", "Date the vendor committed to"),
                Column("delivered_date", "DATE", "Actual delivery date; NULL if not delivered"),
                Column("status", "VARCHAR(20)", "Delivery status", ("Scheduled", "Delivered", "Late")),
                Column("quantity", "INT", "Units delivered"),
                Column("on_time", "BIT", "1 if delivered on or before promised_date; NULL if not delivered"),
            ),
            ("deliveries.po_id = purchase_orders.po_id", "deliveries.vendor_id = vendors.vendor_id"),
        ),
    ]
}

# The fixed reference date the synthetic data was generated against.
DATA_AS_OF = "2026-06-30"
