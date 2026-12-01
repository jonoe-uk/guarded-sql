package dev.jonoe.query.llm;

public record SqlDraft(boolean answerable, String sql, String explanation) {}
