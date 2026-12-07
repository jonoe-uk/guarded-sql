package dev.jonoe.guardedsql.engine;

import dev.jonoe.guardedsql.datasource.QueryResult;
import dev.jonoe.guardedsql.llm.SqlDraft;
import dev.jonoe.guardedsql.llm.Usage;
import dev.jonoe.guardedsql.sql.GuardedSql;
import java.util.List;

public record Plan(SqlDraft draft, GuardedSql guarded, QueryResult result, Usage usage, int attempts,
                   String errorCode, String errorMessage, boolean cached, List<String> generatedSql) {}
