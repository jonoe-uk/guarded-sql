package dev.jonoe.query.datasource;

import dev.jonoe.query.catalog.Role;

/** The only way the API touches the warehouse. Same contract as the Python DataSource. */
public interface QueryDataSource {
    String name();

    QueryResult execute(String sql, Role role, int maxRows);

    boolean ping();
}
