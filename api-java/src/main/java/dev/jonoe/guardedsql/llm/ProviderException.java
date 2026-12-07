package dev.jonoe.guardedsql.llm;

public class ProviderException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final String code;

    public ProviderException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
