package dev.jonoe.guardedsql.llm;

public record SqlDraft(boolean answerable, String sql, String explanation) {}
