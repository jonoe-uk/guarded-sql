package dev.jonoe.guardedsql.llm;

import java.util.Map;

/** One entry of the shared models.yaml (api/app/models.yaml), the registry both backends read. */
public record ModelConfig(String id, String provider, String model, String label, String description,
                          String sqlEffort, String summaryEffort, boolean serverFallbacks, boolean enabled,
                          Pricing pricing) {

    public record Pricing(double inputPerMtok, double outputPerMtok, double cacheReadPerMtok) {}

    @SuppressWarnings("unchecked")
    static ModelConfig fromMap(Map<String, Object> m) {
        Map<String, Object> pr = (Map<String, Object>) m.get("pricing");
        String id = (String) m.get("id");
        if (id == null || !id.matches("^[a-z0-9][a-z0-9.\\-]{1,63}$")) {
            throw new IllegalArgumentException("invalid model id " + id);
        }
        return new ModelConfig(id, (String) m.get("provider"), (String) m.get("model"), (String) m.get("label"),
                (String) m.getOrDefault("description", ""),
                (String) m.getOrDefault("sql_effort", "medium"),
                (String) m.getOrDefault("summary_effort", "low"),
                Boolean.TRUE.equals(m.get("server_fallbacks")),
                !Boolean.FALSE.equals(m.get("enabled")),
                new Pricing(num(pr.get("input_per_mtok")), num(pr.get("output_per_mtok")),
                        num(pr.getOrDefault("cache_read_per_mtok", 0))));
    }

    private static double num(Object o) {
        return ((Number) o).doubleValue();
    }
}
