package dev.jonoe.guardedsql.web;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** Same body as the Python API: unknown fields are rejected (fail-on-unknown-properties). */
public record ChatRequest(
        @NotNull @Size(min = 2, max = 1000) String question,
        UUID conversationId,
        @Pattern(regexp = "^[a-z0-9][a-z0-9.\\-]{1,63}$") String model) {

    /** Strip control characters, as the Python validator does. */
    public String cleanQuestion() {
        StringBuilder sb = new StringBuilder();
        question.codePoints().filter(c -> c == '\n' || c == '\t' || !Character.isISOControl(c)).forEach(sb::appendCodePoint);
        return sb.toString().strip();
    }
}
