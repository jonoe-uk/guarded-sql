"""Result-set comparison: grade a model on what its SQL returns, not on how it was written.

- Column names and column order are ignored; extra columns in the actual result are allowed
  (a model may add a helpful ID or name column) as long as every expected column is present.
- Row order is ignored unless the case is `ordered`.
- Numbers compare after rounding to 2 dp; booleans compare as 0/1.
"""

from __future__ import annotations

from collections import Counter
from collections.abc import Sequence
from dataclasses import dataclass
from typing import Any

MAX_EXTRA_COLUMNS = 4


def normalize(value: Any) -> str:
    if value is None:
        return "∅"
    if isinstance(value, bool):
        return str(int(value))
    if isinstance(value, int | float):
        f = round(float(value), 2)
        return str(int(f)) if f.is_integer() else f"{f:.2f}"
    if isinstance(value, str):
        s = value.strip()
        try:
            return normalize(float(s)) if s and s.replace(".", "", 1).lstrip("-").isdigit() else s
        except ValueError:
            return s
    return str(value)


@dataclass
class Comparison:
    match: bool
    reason: str = ""


def _columns(rows: Sequence[Sequence[str]], width: int) -> list[list[str]]:
    return [[r[i] for r in rows] for i in range(width)]


def compare_results(expected_rows: list[list[Any]], actual_rows: list[list[Any]], ordered: bool = False) -> Comparison:
    exp = [[normalize(v) for v in r] for r in expected_rows]
    act = [[normalize(v) for v in r] for r in actual_rows]
    if len(exp) != len(act):
        return Comparison(False, f"row count {len(act)} != expected {len(exp)}")
    if not exp:
        return Comparison(True)
    m, k = len(exp[0]), len(act[0])
    if k < m:
        return Comparison(False, f"{k} columns, expected at least {m}")
    if k - m > MAX_EXTRA_COLUMNS:
        return Comparison(False, f"too many extra columns ({k} vs {m})")

    exp_cols = _columns(exp, m)
    act_cols = _columns(act, k)
    candidates = [[c for c in range(k) if Counter(act_cols[c]) == Counter(exp_cols[j])] for j in range(m)]
    if any(not c for c in candidates):
        missing = next(j for j, c in enumerate(candidates) if not c)
        return Comparison(False, f"no column matches expected column {missing + 1}")

    target_rows = exp if ordered else None
    target_counter = None if ordered else Counter(map(tuple, exp))

    def search(j: int, chosen: list[int]) -> bool:
        if j == m:
            projected = [tuple(r[c] for c in chosen) for r in act]
            if ordered:
                return projected == [tuple(r) for r in target_rows or []]
            return Counter(projected) == target_counter
        return any(search(j + 1, [*chosen, c]) for c in candidates[j] if c not in chosen)

    if search(0, []):
        return Comparison(True)
    return Comparison(False, "values or row order differ" if ordered else "row values differ")
