package dev.jonoe.guardedsql.llm;

public record Usage(long inputTokens, long outputTokens, long cacheReadTokens, long cacheWriteTokens, String servedBy) {
    public static final Usage ZERO = new Usage(0, 0, 0, 0, "");

    public Usage plus(Usage o) {
        return new Usage(inputTokens + o.inputTokens, outputTokens + o.outputTokens,
                cacheReadTokens + o.cacheReadTokens, cacheWriteTokens + o.cacheWriteTokens,
                o.servedBy == null || o.servedBy.isEmpty() ? servedBy : o.servedBy);
    }

    public long totalInput() {
        return inputTokens + cacheReadTokens + cacheWriteTokens;
    }

    /** Same formula as the Python API: cache writes at 1.25x input (5-minute TTL). */
    public double costUsd(ModelConfig.Pricing p) {
        double c = (inputTokens * p.inputPerMtok() + cacheWriteTokens * p.inputPerMtok() * 1.25
                + cacheReadTokens * p.cacheReadPerMtok() + outputTokens * p.outputPerMtok()) / 1_000_000;
        return Math.round(c * 1_000_000d) / 1_000_000d;
    }
}
