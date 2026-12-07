package dev.jonoe.guardedsql.llm;

import java.util.List;
import java.util.function.Consumer;

/** Provider abstraction: turn a question into SQL, then stream a summary of the result. */
public interface LlmProvider {
    record SqlResult(SqlDraft draft, Usage usage) {}

    SqlResult generateSql(String question, String systemPrompt, List<HistoryTurn> history);

    /** Streams text chunks to {@code onText} and returns the call's usage. */
    Usage streamSummary(String question, String sql, List<String> columns, List<List<Object>> rows,
                        boolean truncated, Consumer<String> onText);
}
