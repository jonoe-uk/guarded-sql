package dev.jonoe.guardedsql.datasource;

public class DataSourceException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public DataSourceException(String message, Throwable cause) {
        super(message, cause);
    }
}
