"""Golden case loading and expected-result fixtures."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

import yaml
from pydantic import BaseModel, Field, model_validator

from app.config import Role


class GoldenCase(BaseModel):
    id: str = Field(pattern=r"^[a-z0-9_]+$")
    question: str
    reference_sql: str | None = None
    ordered: bool = False
    role: Role = "admin"
    expect_refusal: bool = False

    @model_validator(mode="after")
    def _check(self) -> GoldenCase:
        if not self.expect_refusal and not self.reference_sql:
            raise ValueError(f"{self.id}: reference_sql is required unless expect_refusal")
        return self


class Expected(BaseModel):
    columns: list[str]
    rows: list[list[Any]]


def load_cases(regression_dir: Path) -> list[GoldenCase]:
    data = yaml.safe_load((regression_dir / "golden.yaml").read_text(encoding="utf-8"))
    cases = [GoldenCase.model_validate(c) for c in data["cases"]]
    ids = [c.id for c in cases]
    if len(ids) != len(set(ids)):
        raise ValueError("duplicate golden case ids")
    return cases


def expected_path(regression_dir: Path, case_id: str) -> Path:
    return regression_dir / "expected" / f"{case_id}.json"


def load_expected(regression_dir: Path, case_id: str) -> Expected:
    return Expected.model_validate_json(expected_path(regression_dir, case_id).read_text(encoding="utf-8"))


def save_expected(regression_dir: Path, case_id: str, expected: Expected) -> None:
    path = expected_path(regression_dir, case_id)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(expected.model_dump(), indent=1, default=str) + "\n", encoding="utf-8")
