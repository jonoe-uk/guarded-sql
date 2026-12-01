package dev.jonoe.query.sql;

import java.util.Set;

public record GuardedSql(String sql, Set<String> tables, Set<String> columns, int rowCap) {}
