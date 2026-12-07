package dev.jonoe.guardedsql.datasource;

import java.util.List;

public record QueryResult(List<String> columns, List<List<Object>> rows, boolean truncated, long elapsedMs) {
    public int rowCount() {
        return rows.size();
    }
}
