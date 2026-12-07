package dev.jonoe.guardedsql.datasource;

public class QueryTimeoutException extends DataSourceException {
    private static final long serialVersionUID = 1L;

    public QueryTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
