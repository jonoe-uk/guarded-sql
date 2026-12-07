package dev.jonoe.guardedsql.sql;

/** A refused statement. {@code code} is stable and safe to show to users; same codes as the Python guard. */
public class SqlGuardException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final String code;

    public SqlGuardException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
