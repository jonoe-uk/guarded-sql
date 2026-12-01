package dev.jonoe.query.engine;

import dev.jonoe.query.datasource.QueryResult;
import dev.jonoe.query.llm.SqlDraft;
import dev.jonoe.query.llm.Usage;
import dev.jonoe.query.sql.GuardedSql;
import java.util.List;

public record Plan(SqlDraft draft, GuardedSql guarded, QueryResult result, Usage usage, int attempts,
                   String errorCode, String errorMessage, boolean cached, List<String> generatedSql) {}
