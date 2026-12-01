"""Seeded synthetic data generator for jonoe̸ Query.

Every row is fake: company names come from Faker, numbers from a seeded PRNG.
The output is deterministic for a given seed, which is what lets the regression
suite pin expected result sets.

    python data/generate.py --out data/out          # writes one Parquet file per table
"""

from __future__ import annotations

import argparse
import random
from dataclasses import dataclass
from datetime import date, timedelta
from decimal import ROUND_HALF_UP, Decimal
from pathlib import Path
from typing import Any

from faker import Faker

SEED = 20260101
ANCHOR = date(2026, 6, 30)  # fixed "today" so results never drift with the wall clock

CATEGORIES = [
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
]
REGIONS = {
    "UK": ["United Kingdom", "Ireland"],
    "EMEA": ["Germany", "France", "Netherlands", "Spain", "Poland", "UAE"],
    "Americas": ["United States", "Canada", "Brazil", "Mexico"],
    "APAC": ["India", "Singapore", "Australia", "Japan"],
}
RISK = ["Low", "Medium", "High"]
DEPARTMENTS = ["Operations", "Finance", "Technology", "Estates", "Marketing", "HR"]
PROJECT_STATUS = ["Planned", "Active", "On Hold", "Completed", "Cancelled"]
PO_STATUS = ["Draft", "Approved", "Fulfilled", "Cancelled"]
TABLE_ORDER = ["vendors", "projects", "purchase_orders", "invoices", "deliveries"]


def _money(x: float) -> Decimal:
    return Decimal(str(x)).quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)


@dataclass
class Dataset:
    tables: dict[str, list[dict[str, Any]]]

    def counts(self) -> dict[str, int]:
        return {k: len(v) for k, v in self.tables.items()}


def generate(seed: int = SEED, n_vendors: int = 120, n_projects: int = 40, n_pos: int = 1500) -> Dataset:
    rng = random.Random(seed)  # noqa: S311 - deterministic synthetic data, not crypto
    fake = Faker("en_GB")
    fake.seed_instance(seed)

    # ---- vendors -------------------------------------------------------------------
    vendors: list[dict[str, Any]] = []
    used_names: set[str] = set()
    for vid in range(1, n_vendors + 1):
        name = fake.company()
        while name in used_names:
            name = fake.company()
        used_names.add(name)
        region = rng.choices(list(REGIONS), weights=[4, 3, 2, 2])[0]
        vendors.append(
            {
                "vendor_id": vid,
                "vendor_name": name,
                "category": rng.choice(CATEGORIES),
                "country": rng.choice(REGIONS[region]),
                "region": region,
                "risk_rating": rng.choices(RISK, weights=[6, 3, 1])[0],
                "onboarded_date": ANCHOR - timedelta(days=rng.randint(30, 365 * 6)),
                "is_active": rng.random() > 0.12,
            }
        )

    # ---- projects ------------------------------------------------------------------
    projects: list[dict[str, Any]] = []
    for pid in range(1, n_projects + 1):
        start = ANCHOR - timedelta(days=rng.randint(60, 900))
        status = rng.choices(PROJECT_STATUS, weights=[2, 6, 1, 4, 1])[0]
        end = start + timedelta(days=rng.randint(90, 720)) if status in ("Completed", "Cancelled") else None
        projects.append(
            {
                "project_id": pid,
                "project_code": f"PRJ-{pid:04d}",
                "project_name": f"{fake.catch_phrase().title()}",
                "region": rng.choice(list(REGIONS)),
                "department": rng.choice(DEPARTMENTS),
                "status": status,
                "start_date": start,
                "end_date": end,
                "budget_gbp": _money(rng.randrange(50, 5000) * 1000),
                "is_confidential": rng.random() < 0.15,
            }
        )

    # ---- purchase orders -----------------------------------------------------------
    pos: list[dict[str, Any]] = []
    for po_id in range(1, n_pos + 1):
        v = rng.choice(vendors)
        p = rng.choice(projects)
        window = min(400, (ANCHOR - p["start_date"]).days)
        order_date = p["start_date"] + timedelta(days=rng.randint(0, window))
        pos.append(
            {
                "po_id": po_id,
                "po_number": f"PO-{100000 + po_id}",
                "vendor_id": v["vendor_id"],
                "project_id": p["project_id"],
                "order_date": order_date,
                "status": rng.choices(PO_STATUS, weights=[1, 3, 8, 1])[0],
                "total_amount_gbp": _money(round(rng.lognormvariate(9, 1.1), 2)),
            }
        )

    # ---- invoices ------------------------------------------------------------------
    invoices: list[dict[str, Any]] = []
    iid = 0
    for po in pos:
        if po["status"] in ("Draft", "Cancelled"):
            continue
        n_inv = rng.choices([1, 2], weights=[4, 1])[0]
        for k in range(n_inv):
            iid += 1
            inv_date = po["order_date"] + timedelta(days=rng.randint(5, 60) + 30 * k)
            inv_date = min(inv_date, ANCHOR)
            due = inv_date + timedelta(days=rng.choice([30, 45, 60]))
            roll = rng.random()
            if roll < 0.70:
                paid: date | None = inv_date + timedelta(days=rng.randint(10, 75))
                if paid > ANCHOR:
                    paid = None
            else:
                paid = None
            if paid is not None:
                status = "Paid"
            elif roll > 0.97:
                status = "Disputed"
            elif due < ANCHOR:
                status = "Overdue"
            else:
                status = "Open"
            amount = _money(float(po["total_amount_gbp"]) / n_inv)
            tax = _money(float(amount) * 0.2)
            invoices.append(
                {
                    "invoice_id": iid,
                    "invoice_number": f"INV-{200000 + iid}",
                    "po_id": po["po_id"],
                    "vendor_id": po["vendor_id"],
                    "invoice_date": inv_date,
                    "due_date": due,
                    "paid_date": paid,
                    "status": status,
                    "amount_gbp": amount,
                    "tax_gbp": tax,
                    "total_gbp": amount + tax,
                }
            )

    # ---- deliveries ----------------------------------------------------------------
    deliveries: list[dict[str, Any]] = []
    did = 0
    for po in pos:
        if po["status"] not in ("Approved", "Fulfilled"):
            continue
        for _ in range(rng.choices([1, 2], weights=[3, 1])[0]):
            did += 1
            promised = po["order_date"] + timedelta(days=rng.randint(7, 45))
            delivered: date | None
            if po["status"] == "Fulfilled" or rng.random() < 0.4:
                slip = rng.randint(-6, 0) if rng.random() < 0.78 else rng.randint(1, 21)
                delivered = promised + timedelta(days=slip)
                if delivered > ANCHOR:
                    delivered = None
            else:
                delivered = None
            if delivered is None:
                status, on_time = ("Late" if promised < ANCHOR else "Scheduled"), None
            else:
                status, on_time = "Delivered", delivered <= promised
            deliveries.append(
                {
                    "delivery_id": did,
                    "po_id": po["po_id"],
                    "vendor_id": po["vendor_id"],
                    "promised_date": promised,
                    "delivered_date": delivered,
                    "status": status,
                    "quantity": rng.randint(1, 500),
                    "on_time": on_time,
                }
            )

    return Dataset(
        {
            "vendors": vendors,
            "projects": projects,
            "purchase_orders": pos,
            "invoices": invoices,
            "deliveries": deliveries,
        }
    )


def write_parquet(ds: Dataset, out: Path) -> list[Path]:
    import pyarrow as pa
    import pyarrow.parquet as pq

    out.mkdir(parents=True, exist_ok=True)
    paths = []
    for name in TABLE_ORDER:
        rows = ds.tables[name]
        table = pa.Table.from_pylist(rows)
        # Fabric COPY INTO maps decimal128(18,2) -> DECIMAL(18,2) and date32 -> DATE.
        fields = []
        for f in table.schema:
            if pa.types.is_decimal(f.type):
                fields.append(pa.field(f.name, pa.decimal128(18, 2)))
            else:
                fields.append(f)
        table = table.cast(pa.schema(fields))
        path = out / f"{name}.parquet"
        pq.write_table(table, path)
        paths.append(path)
    return paths


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--seed", type=int, default=SEED)
    ap.add_argument("--out", type=Path, default=Path(__file__).parent / "out")
    args = ap.parse_args()
    ds = generate(args.seed)
    for p in write_parquet(ds, args.out):
        print(f"wrote {p}")
    print(ds.counts())


if __name__ == "__main__":
    main()
