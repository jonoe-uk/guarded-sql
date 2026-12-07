package dev.jonoe.guardedsql.sql;

import dev.jonoe.guardedsql.catalog.Catalog;
import dev.jonoe.guardedsql.catalog.RolePolicy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.expression.Alias;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.ExpressionVisitorAdapter;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.JdbcNamedParameter;
import net.sf.jsqlparser.expression.JdbcParameter;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.UserVariable;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.Statements;
import net.sf.jsqlparser.statement.select.AllColumns;
import net.sf.jsqlparser.statement.select.AllTableColumns;
import net.sf.jsqlparser.statement.select.Fetch;
import net.sf.jsqlparser.statement.select.FromItem;
import net.sf.jsqlparser.statement.select.GroupByElement;
import net.sf.jsqlparser.statement.select.Join;
import net.sf.jsqlparser.statement.select.Limit;
import net.sf.jsqlparser.statement.select.OrderByElement;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import net.sf.jsqlparser.statement.select.SetOperationList;
import net.sf.jsqlparser.statement.select.Top;
import net.sf.jsqlparser.statement.select.WithItem;

/**
 * SQL guard: the gate every model-generated statement passes before execution. Same rules and
 * error codes as api/app/sql_guard.py, checked against the shared contracts/guard-cases.json:
 *
 * <ol>
 *   <li>Parses (JSqlParser, T-SQL square brackets); unparseable input is refused.
 *   <li>Exactly one statement, a read query: SELECT, set operation, or CTE + SELECT.
 *   <li>No SELECT INTO, variables, parameters or temp tables anywhere in the tree.
 *   <li>Only tables in the role's allowlist, in schema dbo, in the current database.
 *   <li>Every column resolves to one the role may read; {@code *} expands to permitted columns.
 *   <li>Only allowlisted functions.
 *   <li>A TOP N cap is forced on the outermost query.
 * </ol>
 */
public final class SqlGuard {

    static final Set<String> ALLOWED_FUNCTIONS = Set.of(
            "COUNT", "COUNT_BIG", "SUM", "AVG", "MIN", "MAX", "STDEV", "STDEVP", "VAR", "VARP", "STRING_AGG",
            "ROUND", "ABS", "CEILING", "FLOOR", "POWER", "SQRT", "SIGN", "SQUARE",
            "YEAR", "MONTH", "DAY", "DATEADD", "DATEDIFF", "DATEDIFF_BIG", "DATEPART", "DATENAME", "DATEFROMPARTS",
            "EOMONTH", "DATETRUNC", "GETDATE", "SYSDATETIME", "CURRENT_TIMESTAMP",
            "ISNULL", "COALESCE", "NULLIF", "IIF", "CHOOSE", "TRY_CAST", "TRY_CONVERT", "CONVERT", "CAST", "FORMAT",
            "UPPER", "LOWER", "LEN", "LTRIM", "RTRIM", "TRIM", "SUBSTRING", "LEFT", "RIGHT", "REPLACE", "CONCAT",
            "CONCAT_WS", "CHARINDEX",
            "ROW_NUMBER", "RANK", "DENSE_RANK", "NTILE", "LAG", "LEAD", "FIRST_VALUE", "LAST_VALUE",
            "PERCENTILE_CONT", "PERCENTILE_DISC");

    private static final int MAX_SQL_LENGTH = 8000;

    public GuardedSql guard(String sql, RolePolicy policy, int maxRows) {
        if (sql == null || sql.isBlank() || sql.length() > MAX_SQL_LENGTH) {
            throw new SqlGuardException("invalid_sql", "SQL is empty or too long");
        }
        Statements statements;
        try {
            statements = CCJSqlParserUtil.parseStatements(sql, p -> p.withSquareBracketQuotation(true));
        } catch (JSQLParserException | RuntimeException e) {
            throw new SqlGuardException("parse_error", "could not parse SQL: " + firstLine(e));
        }
        List<Statement> list = statements.stream().filter(s -> s != null).toList();
        if (list.size() != 1) {
            throw new SqlGuardException("multiple_statements", "exactly one statement is allowed");
        }
        if (!(list.get(0) instanceof Select select)) {
            throw new SqlGuardException("forbidden_statement",
                    list.get(0).getClass().getSimpleName() + " is not allowed; SELECT only");
        }

        Analysis analysis = new Analysis(policy);
        analysis.select(select, null, Set.of());
        String capped = cap(select, maxRows);
        return new GuardedSql(capped, analysis.tables, analysis.columns, maxRows);
    }

    // ---------------------------------------------------------------------------------------------
    // Scope analysis
    // ---------------------------------------------------------------------------------------------

    /** A FROM source visible in a query scope: a base table, or a derived table / CTE. */
    private record Source(String alias, String table, Set<String> outputColumns, boolean opaque) {
        boolean base() {
            return table != null;
        }
    }

    private static final class Scope {
        final Map<String, Source> sources = new LinkedHashMap<>();
        final Set<String> selectAliases = new HashSet<>();
        final Scope outer;

        Scope(Scope outer) {
            this.outer = outer;
        }
    }

    private static final class Analysis {
        final RolePolicy policy;
        final Set<String> tables = new HashSet<>();
        final Set<String> columns = new HashSet<>();

        Analysis(RolePolicy policy) {
            this.policy = policy;
        }

        /** Analyse a query and return its output column names (empty set + opaque when unknown). */
        Source select(Select select, Scope outer, Set<String> inheritedCtes) {
            Set<String> ctes = new HashSet<>(inheritedCtes);
            Map<String, Source> cteSources = new HashMap<>();
            List<WithItem<?>> withItems = select.getWithItemsList();
            if (withItems != null) {
                for (WithItem<?> w : withItems) {
                    Source inner = select(w.getSelect(), outer, ctes);
                    String name = lower(w.getAlias().getName());
                    ctes.add(name);
                    cteSources.put(name, new Source(name, null, inner.outputColumns(), inner.opaque()));
                }
            }
            if (select instanceof PlainSelect ps) {
                return plain(ps, outer, ctes, cteSources);
            }
            if (select instanceof SetOperationList sol) {
                Source first = null;
                for (Select s : sol.getSelects()) {
                    Source r = select(s, outer, ctes);
                    if (first == null) {
                        first = r;
                    }
                }
                return first == null ? new Source(null, null, Set.of(), true) : first;
            }
            if (select instanceof ParenthesedSelect p) {
                return select(p.getSelect(), outer, ctes);
            }
            throw new SqlGuardException("forbidden_statement", "only SELECT queries are allowed");
        }

        Source plain(PlainSelect ps, Scope outer, Set<String> ctes, Map<String, Source> cteSources) {
            if (ps.getIntoTables() != null && !ps.getIntoTables().isEmpty()) {
                throw new SqlGuardException("forbidden_statement", "Into is not allowed; SELECT only");
            }
            Top top = ps.getTop();
            if (top != null && (top.isPercentage() || top.isWithTies())) {
                throw new SqlGuardException("forbidden_limit", "TOP PERCENT / WITH TIES is not allowed");
            }
            Scope scope = new Scope(outer);
            if (ps.getFromItem() != null) {
                addSource(scope, ps.getFromItem(), ctes, cteSources);
            }
            if (ps.getJoins() != null) {
                for (Join j : ps.getJoins()) {
                    addSource(scope, j.getFromItem(), ctes, cteSources);
                }
            }
            for (SelectItem<?> item : ps.getSelectItems()) {
                if (item.getAlias() != null) {
                    scope.selectAliases.add(lower(item.getAlias().getName()));
                }
            }

            ExprWalker walker = new ExprWalker(this, scope, ctes);
            ps.setSelectItems(expandStars(ps.getSelectItems(), scope));
            Set<String> outputs = new HashSet<>();
            boolean opaque = false;
            for (SelectItem<?> item : ps.getSelectItems()) {
                Expression e = item.getExpression();
                if (e instanceof AllColumns || e instanceof AllTableColumns) {
                    opaque = true; // star over a derived table: checked inside that table
                } else {
                    e.accept(walker, null);
                }
                if (item.getAlias() != null) {
                    outputs.add(lower(item.getAlias().getName()));
                } else if (e instanceof Column c) {
                    outputs.add(lower(c.getColumnName()));
                }
            }
            if (ps.getJoins() != null) {
                for (Join j : ps.getJoins()) {
                    for (Expression on : j.getOnExpressions()) {
                        on.accept(walker, null);
                    }
                }
            }
            visit(ps.getWhere(), walker);
            visit(ps.getHaving(), walker);
            visit(ps.getQualify(), walker);
            GroupByElement gb = ps.getGroupBy();
            if (gb != null && gb.getGroupByExpressionList() != null) {
                for (Object e : gb.getGroupByExpressionList()) {
                    ((Expression) e).accept(walker, null);
                }
            }
            if (ps.getOrderByElements() != null) {
                for (OrderByElement o : ps.getOrderByElements()) {
                    o.getExpression().accept(walker, null);
                }
            }
            rewriteCountStar(ps, scope);
            return new Source(null, null, outputs, opaque);
        }

        private static void visit(Expression e, ExprWalker walker) {
            if (e != null) {
                e.accept(walker, null);
            }
        }

        void addSource(Scope scope, FromItem item, Set<String> ctes, Map<String, Source> cteSources) {
            if (item instanceof Table t) {
                String name = lower(t.getName());
                String alias = t.getAlias() != null ? lower(t.getAlias().getName()) : name;
                if (name.startsWith("#") || name.startsWith("@")) {
                    throw new SqlGuardException("forbidden_identifier", "variables and temp tables are not allowed");
                }
                if (t.getDatabase() != null && t.getDatabase().getDatabaseName() != null) {
                    throw new SqlGuardException("forbidden_source", "cross-database references are not allowed");
                }
                String schema = t.getSchemaName() == null ? "" : lower(t.getSchemaName());
                if (schema.isEmpty() && ctes.contains(name)) {
                    Source cte = cteSources.get(name);
                    scope.sources.put(alias, new Source(alias, null,
                            cte == null ? Set.of() : cte.outputColumns(), cte == null || cte.opaque()));
                    return;
                }
                if (!schema.isEmpty() && !schema.equals(Catalog.SCHEMA)) {
                    throw new SqlGuardException("forbidden_table", "schema " + t.getSchemaName() + " is not allowed");
                }
                if (!policy.tables().contains(name)) {
                    if (Catalog.TABLES.containsKey(name)) {
                        throw new SqlGuardException("table_not_permitted",
                                "your role (" + policy.role().id() + ") cannot read table " + name);
                    }
                    throw new SqlGuardException("unknown_table", "unknown table " + name);
                }
                tables.add(name);
                scope.sources.put(alias, new Source(alias, name, Set.of(), false));
            } else if (item instanceof ParenthesedSelect p) {
                Source inner = select(p.getSelect(), scope.outer, ctes);
                Alias a = p.getAlias();
                String alias = a == null ? "_derived" + scope.sources.size() : lower(a.getName());
                scope.sources.put(alias, new Source(alias, null, inner.outputColumns(), inner.opaque()));
            } else {
                throw new SqlGuardException("forbidden_source", "only plain tables may be queried");
            }
        }

        /** {@code *} and {@code t.*} over base tables become the role's permitted columns. */
        List<SelectItem<?>> expandStars(List<SelectItem<?>> items, Scope scope) {
            List<SelectItem<?>> out = new ArrayList<>();
            for (SelectItem<?> item : items) {
                Expression e = item.getExpression();
                List<Source> targets = new ArrayList<>();
                if (e instanceof AllTableColumns atc) {
                    Source s = scope.sources.get(lower(atc.getTable().getName()));
                    if (s == null) {
                        throw new SqlGuardException("unknown_column", "unknown table in " + atc);
                    }
                    targets.add(s);
                } else if (e instanceof AllColumns) {
                    targets.addAll(scope.sources.values());
                } else {
                    out.add(item);
                    continue;
                }
                for (Source s : targets) {
                    if (!s.base()) {
                        out.add(SelectItem.from(new AllTableColumns(new Table(s.alias()))));
                        continue;
                    }
                    for (String col : Catalog.TABLES.get(s.table()).columnNames()) {
                        if (policy.allows(s.table(), col)) {
                            out.add(SelectItem.from(new Column(new Table(s.alias()), col)));
                        }
                    }
                }
            }
            return out;
        }

        void resolve(Column column, Scope scope) {
            String col = lower(column.getColumnName());
            Table qualifier = column.getTable();
            String q = qualifier == null || qualifier.getName() == null ? null : lower(qualifier.getName());
            for (Scope s = scope; s != null; s = s.outer) {
                if (q != null) {
                    Source src = s.sources.get(q);
                    if (src == null) {
                        continue;
                    }
                    check(src, col);
                    return;
                }
                List<Source> matches = new ArrayList<>();
                for (Source src : s.sources.values()) {
                    if (src.base() ? Catalog.TABLES.get(src.table()).hasColumn(col)
                            : src.outputColumns().contains(col) || src.opaque()) {
                        matches.add(src);
                    }
                }
                List<Source> concrete = matches.stream()
                        .filter(m -> m.base() || m.outputColumns().contains(col)).toList();
                if (concrete.size() > 1) {
                    throw new SqlGuardException("unknown_column", "ambiguous column " + col);
                }
                if (concrete.size() == 1) {
                    check(concrete.get(0), col);
                    return;
                }
                if (!matches.isEmpty()) {
                    return; // only opaque derived sources: their own scope was checked
                }
                if (s.selectAliases.contains(col)) {
                    return; // ORDER BY / HAVING referring to a projection alias
                }
            }
            if (isKeywordLiteral(col)) {
                return;
            }
            throw new SqlGuardException("unknown_column", "Column '" + column.getColumnName() + "' could not be resolved");
        }

        void check(Source src, String col) {
            if (!src.base()) {
                if (src.opaque() || src.outputColumns().contains(col)) {
                    return; // the derived table's own scope already checked what it exposes
                }
                boolean restricted = policy.tables().stream()
                        .anyMatch(t -> Catalog.TABLES.get(t).hasColumn(col) && !policy.allows(t, col));
                throw new SqlGuardException(restricted ? "column_not_permitted" : "unknown_column",
                        restricted ? "query uses a column your role (" + policy.role().id() + ") cannot read: " + col
                                : "Column '" + col + "' could not be resolved");
            }
            if (!Catalog.TABLES.get(src.table()).hasColumn(col)) {
                throw new SqlGuardException("unknown_column", "Column '" + col + "' could not be resolved");
            }
            if (!policy.allows(src.table(), col)) {
                throw new SqlGuardException("column_not_permitted",
                        "your role (" + policy.role().id() + ") cannot read " + src.table() + "." + col);
            }
            columns.add(src.table() + "." + col);
        }

        /**
         * COUNT(*) over a table with column-level grants needs SELECT on every column in SQL Server and
         * Fabric. In a single-table scope COUNT(*) equals COUNT(primary key), which needs only that column.
         */
        void rewriteCountStar(PlainSelect ps, Scope scope) {
            if (scope.sources.size() != 1) {
                return;
            }
            Source only = scope.sources.values().iterator().next();
            if (!only.base() || !policy.restricts(only.table())) {
                return;
            }
            String pk = Catalog.TABLES.get(only.table()).columns().get(0).name();
            ExpressionVisitorAdapter<Void> rewriter = new ExpressionVisitorAdapter<>() {
                @Override
                public <S> Void visit(Function f, S context) {
                    if ("COUNT".equalsIgnoreCase(f.getName()) && isStar(f) && !f.isDistinct()) {
                        f.setAllColumns(false);
                        f.setParameters(new ExpressionList<>(new Column(new Table(only.alias()), pk)));
                    }
                    return super.visit(f, context);
                }

                @Override
                public <S> Void visit(ParenthesedSelect s, S context) {
                    return null; // inner scopes handle themselves
                }
            };
            for (SelectItem<?> item : ps.getSelectItems()) {
                item.getExpression().accept(rewriter, null);
            }
            if (ps.getHaving() != null) {
                ps.getHaving().accept(rewriter, null);
            }
            if (ps.getOrderByElements() != null) {
                for (OrderByElement o : ps.getOrderByElements()) {
                    o.getExpression().accept(rewriter, null);
                }
            }
        }
    }

    private static boolean isStar(Function f) {
        if (f.isAllColumns()) {
            return true;
        }
        ExpressionList<?> params = f.getParameters();
        return params != null && params.size() == 1 && params.get(0) instanceof AllColumns;
    }

    private static boolean isKeywordLiteral(String col) {
        // JSqlParser surfaces date-part keywords (DATEDIFF(day, ...)) and booleans as bare columns.
        return Set.of("day", "month", "year", "week", "quarter", "hour", "minute", "second", "dayofyear",
                "weekday", "dd", "mm", "yy", "yyyy", "wk", "qq", "true", "false").contains(col);
    }

    /** Walks expressions: resolves columns, checks functions, descends into subqueries. */
    private static final class ExprWalker extends ExpressionVisitorAdapter<Void> {
        private final Analysis analysis;
        private final Scope scope;
        private final Set<String> ctes;

        ExprWalker(Analysis analysis, Scope scope, Set<String> ctes) {
            this.analysis = analysis;
            this.scope = scope;
            this.ctes = ctes;
        }

        @Override
        public <S> Void visit(Column column, S context) {
            analysis.resolve(column, scope);
            return null;
        }

        @Override
        public <S> Void visit(Function function, S context) {
            String name = function.getName() == null ? "" : function.getName().toUpperCase(Locale.ROOT);
            if (name.contains(".") || !ALLOWED_FUNCTIONS.contains(name)) {
                throw new SqlGuardException("forbidden_function", "function " + name + " is not allowed");
            }
            if (isStar(function)) {
                return null;
            }
            return super.visit(function, context);
        }

        @Override
        public <S> Void visit(ParenthesedSelect select, S context) {
            analysis.select(select.getSelect(), scope, ctes);
            return null;
        }

        @Override
        public <S> Void visit(Select select, S context) {
            analysis.select(select, scope, ctes);
            return null;
        }

        @Override
        public <S> Void visit(UserVariable variable, S context) {
            throw new SqlGuardException("forbidden_statement", "Parameter is not allowed; SELECT only");
        }

        @Override
        public <S> Void visit(JdbcParameter parameter, S context) {
            throw new SqlGuardException("forbidden_statement", "Parameter is not allowed; SELECT only");
        }

        @Override
        public <S> Void visit(JdbcNamedParameter parameter, S context) {
            throw new SqlGuardException("forbidden_statement", "Parameter is not allowed; SELECT only");
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Row cap
    // ---------------------------------------------------------------------------------------------

    static String cap(Select select, int maxRows) {
        if (select instanceof PlainSelect ps) {
            Fetch fetch = ps.getFetch();
            if (fetch != null) {
                if (!(fetch.getExpression() instanceof LongValue lv) || lv.getValue() > maxRows) {
                    fetch.setExpression(new LongValue(maxRows));
                }
                return ps.toString();
            }
            Limit limit = ps.getLimit();
            Top top = ps.getTop();
            if (limit != null) { // LIMIT is not T-SQL; convert it to TOP
                ps.setLimit(null);
                long n = limit.getRowCount() instanceof LongValue lv ? lv.getValue() : maxRows;
                top = new Top();
                top.setExpression(new LongValue(Math.min(n, maxRows)));
                ps.setTop(top);
            } else if (top == null) {
                top = new Top();
                top.setExpression(new LongValue(maxRows));
                ps.setTop(top);
            } else if (!(top.getExpression() instanceof LongValue lv) || lv.getValue() > maxRows) {
                top.setExpression(new LongValue(maxRows));
                top.setParenthesis(false);
            }
            return ps.toString();
        }
        // Set operations (and anything else): wrap, hoisting the CTE list and the ORDER BY.
        List<WithItem<?>> with = select.getWithItemsList();
        List<OrderByElement> order = select.getOrderByElements();
        select.setWithItemsList(null);
        select.setOrderByElements(null);
        StringBuilder sb = new StringBuilder();
        if (with != null && !with.isEmpty()) {
            sb.append("WITH ");
            for (int i = 0; i < with.size(); i++) {
                sb.append(i == 0 ? "" : ", ").append(with.get(i));
            }
            sb.append(' ');
        }
        sb.append("SELECT TOP ").append(maxRows).append(" * FROM (").append(select).append(") AS capped");
        if (order != null && !order.isEmpty()) {
            sb.append(" ORDER BY ");
            for (int i = 0; i < order.size(); i++) {
                sb.append(i == 0 ? "" : ", ").append(order.get(i));
            }
        }
        return sb.toString();
    }

    private static String lower(String s) {
        String v = s == null ? "" : s;
        if (v.startsWith("[") && v.endsWith("]")) {
            v = v.substring(1, v.length() - 1);
        }
        return v.toLowerCase(Locale.ROOT);
    }

    private static String firstLine(Throwable e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        int nl = m.indexOf('\n');
        return nl < 0 ? m : m.substring(0, nl);
    }
}
