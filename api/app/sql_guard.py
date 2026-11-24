"""SQL guard: the gate every model-generated statement passes through before execution.

Rules (all enforced on the parsed AST, never with string matching):
  1. Parses as T-SQL (sqlglot, `tsql` dialect); anything unparseable is rejected.
  2. Exactly one statement, and it is a read query (SELECT / set operation / CTE + SELECT).
  3. No DML/DDL anywhere in the tree, no SELECT INTO, no EXEC, no variables or @@globals.
  4. Only tables in the role's allowlist, in schema dbo, in the current database.
  5. Every column resolves (after star expansion) to a column the role may read.
  6. Only allowlisted functions; OPENROWSET and friends are refused.
  7. A TOP N cap is forced on the outermost query.
"""

from __future__ import annotations

from dataclasses import dataclass, field

import sqlglot
from sqlglot import exp
from sqlglot.errors import OptimizeError, ParseError
from sqlglot.optimizer.qualify import qualify
from sqlglot.optimizer.scope import Scope, traverse_scope

from app.catalog import SCHEMA, TABLES
from app.rbac import RolePolicy

DIALECT = "tsql"

FORBIDDEN_NODES: tuple[type[exp.Expression], ...] = (
    exp.Insert,
    exp.Update,
    exp.Delete,
    exp.Merge,
    exp.Create,
    exp.Drop,
    exp.Alter,
    exp.Command,
    exp.Into,
    exp.Transaction,
    exp.Commit,
    exp.Rollback,
    exp.Use,
    exp.Set,
    exp.Grant,
    exp.Execute,
    exp.TruncateTable,
    exp.Copy,
    exp.LoadData,
    exp.Pragma,
    exp.Parameter,
    exp.Placeholder,
    exp.SessionParameter,
    exp.Lock,
)

# Functions sqlglot does not map to a typed node arrive as exp.Anonymous; only these are allowed.
ALLOWED_ANONYMOUS_FUNCTIONS = frozenset(
    {
        "EOMONTH",
        "DATEFROMPARTS",
        "ISNULL",
        "IIF",
        "FORMAT",
        "STRING_AGG",
        "DATENAME",
        "CHOOSE",
        "NULLIF",
        "TRY_CAST",
        "TRY_CONVERT",
        "LEN",
        "LTRIM",
        "RTRIM",
        "CHARINDEX",
        "STDEV",
        "STDEVP",
        "VAR",
        "VARP",
        "SIGN",
        "SQUARE",
        "FLOOR",
        "CEILING",
        "PERCENTILE_CONT",
        "PERCENTILE_DISC",
        "GETDATE",
        "SYSDATETIME",
        "CURRENT_TIMESTAMP",
    }
)
BLOCKED_FUNCTION_PREFIXES = ("OPEN", "XP_", "SP_", "FN_", "HAS_PERMS", "DB_", "SUSER", "USER_")


class SqlGuardError(ValueError):
    """Raised when a statement is refused. `code` is stable and safe to show to users."""

    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code
        self.message = message


@dataclass
class GuardedSql:
    sql: str
    tables: set[str] = field(default_factory=set)
    columns: set[str] = field(default_factory=set)
    row_cap: int = 0


def _schema_for(policy: RolePolicy) -> dict[str, object]:
    return {
        SCHEMA: {t: {c.name: c.type for c in TABLES[t].columns if c.name in policy.columns[t]} for t in policy.tables}
    }


def _full_schema() -> dict[str, object]:
    return {SCHEMA: {t.name: {c.name: c.type for c in t.columns} for t in TABLES.values()}}


def _check_nodes(tree: exp.Expression) -> None:
    for node in tree.walk():
        if isinstance(node, FORBIDDEN_NODES):
            raise SqlGuardError("forbidden_statement", f"{type(node).__name__} is not allowed; SELECT only")
        if isinstance(node, exp.Anonymous):
            name = str(node.name).upper()
            if name.startswith(BLOCKED_FUNCTION_PREFIXES) or name not in ALLOWED_ANONYMOUS_FUNCTIONS:
                raise SqlGuardError("forbidden_function", f"function {name} is not allowed")
        if isinstance(node, exp.Identifier) and node.name.startswith(("@", "#")):
            raise SqlGuardError("forbidden_identifier", "variables and temp tables are not allowed")


def _check_tables(tree: exp.Expression, policy: RolePolicy) -> set[str]:
    cte_names = {cte.alias_or_name.lower() for cte in tree.find_all(exp.CTE)}
    used: set[str] = set()
    for table in tree.find_all(exp.Table):
        if not isinstance(table.this, exp.Identifier):
            raise SqlGuardError("forbidden_source", "only plain tables may be queried")
        name = table.name.lower()
        if table.args.get("catalog") is not None:
            raise SqlGuardError("forbidden_source", "cross-database references are not allowed")
        db = table.db.lower() if table.db else ""
        if not db and name in cte_names:
            continue
        if db not in ("", SCHEMA):
            raise SqlGuardError("forbidden_table", f"schema {table.db} is not allowed")
        if name not in policy.tables:
            if name in TABLES:
                raise SqlGuardError("table_not_permitted", f"your role ({policy.role}) cannot read table {name}")
            raise SqlGuardError("unknown_table", f"unknown table {name}")
        used.add(name)
    return used


def _check_columns(tree: exp.Expression, policy: RolePolicy) -> set[str]:
    used: set[str] = set()
    for scope in traverse_scope(tree):
        for column in scope.columns:
            source = scope.sources.get(column.table)
            if isinstance(source, exp.Table):
                table = source.name.lower()
                col = column.name.lower()
                if not policy.allows(table, col):
                    raise SqlGuardError("column_not_permitted", f"your role ({policy.role}) cannot read {table}.{col}")
                used.add(f"{table}.{col}")
            elif source is None or not isinstance(source, Scope):
                # Columns referencing projections by alias (e.g. ORDER BY total) have no table.
                if column.table:
                    raise SqlGuardError("unknown_column", f"cannot resolve column {column.sql()}")
    return used


def _qualify(tree: exp.Expression, policy: RolePolicy) -> exp.Expression:
    try:
        return qualify(
            tree.copy(),
            schema=_schema_for(policy),
            db=SCHEMA,
            dialect=DIALECT,
            validate_qualify_columns=True,
            identify=False,
            quote_identifiers=False,
        )
    except OptimizeError as role_err:
        # Distinguish "not permitted" from "does not exist" for a useful error.
        try:
            qualify(
                tree.copy(),
                schema=_full_schema(),
                db=SCHEMA,
                dialect=DIALECT,
                validate_qualify_columns=True,
                identify=False,
                quote_identifiers=False,
            )
        except OptimizeError as full_err:
            raise SqlGuardError("unknown_column", str(full_err).splitlines()[0]) from full_err
        raise SqlGuardError(
            "column_not_permitted",
            f"query uses a column your role ({policy.role}) cannot read: {str(role_err).splitlines()[0]}",
        ) from role_err


def _rewrite_count_star(tree: exp.Expression, policy: RolePolicy) -> None:
    """COUNT(*) over a table with column-level grants needs SELECT on *every* column in SQL Server
    and Fabric, so it fails for a role that may not read some of them. In a single-table scope,
    COUNT(*) equals COUNT(primary key) (the first column, always NOT NULL), which only needs that column."""
    for scope in traverse_scope(tree):
        if len(scope.sources) != 1:
            continue
        alias, source = next(iter(scope.sources.items()))
        if not isinstance(source, exp.Table):
            continue
        table = source.name.lower()
        if policy.columns[table] == frozenset(TABLES[table].column_names()):
            continue
        pk = TABLES[table].columns[0].name
        for count in scope.find_all(exp.Count):
            if isinstance(count.this, exp.Star) and not count.args.get("distinct"):
                count.set("this", exp.column(pk, table=alias))


def _cap_rows(tree: exp.Expression, max_rows: int) -> exp.Expression:
    if isinstance(tree, exp.SetOperation):
        order = tree.args.get("order")
        if order is not None:
            tree.set("order", None)
        wrapped = exp.select("*").from_(tree.subquery("capped"))
        if order is not None:
            wrapped.set("order", order)
        return wrapped.limit(max_rows)

    assert isinstance(tree, exp.Select)
    limit = tree.args.get("limit")
    if isinstance(limit, exp.Fetch):
        count = limit.args.get("count")
        if not isinstance(count, exp.Literal) or int(count.this) > max_rows:
            limit.set("count", exp.Literal.number(max_rows))
        return tree
    if isinstance(limit, exp.Limit):
        if limit.args.get("limit_options") is not None:  # PERCENT / WITH TIES
            raise SqlGuardError("forbidden_limit", "TOP PERCENT / WITH TIES is not allowed")
        value = limit.expression
        if not isinstance(value, exp.Literal) or value.is_string or int(value.this) > max_rows:
            limit.set("expression", exp.Literal.number(max_rows))
        return tree
    return tree.limit(max_rows)


def guard_sql(sql: str, policy: RolePolicy, max_rows: int) -> GuardedSql:
    if not sql or len(sql) > 8000:
        raise SqlGuardError("invalid_sql", "SQL is empty or too long")
    try:
        statements = [s for s in sqlglot.parse(sql, read=DIALECT) if s is not None]
    except ParseError as e:
        raise SqlGuardError("parse_error", f"could not parse SQL: {str(e).splitlines()[0]}") from e
    if len(statements) != 1:
        raise SqlGuardError("multiple_statements", "exactly one statement is allowed")
    tree = statements[0]
    if not isinstance(tree, exp.Select | exp.SetOperation):
        raise SqlGuardError("forbidden_statement", "only SELECT queries are allowed")

    _check_nodes(tree)
    tables = _check_tables(tree, policy)
    qualified = _qualify(tree, policy)
    columns = _check_columns(qualified, policy)
    _rewrite_count_star(qualified, policy)
    capped = _cap_rows(qualified, max_rows)
    return GuardedSql(sql=capped.sql(dialect=DIALECT), tables=tables, columns=columns, row_cap=max_rows)
