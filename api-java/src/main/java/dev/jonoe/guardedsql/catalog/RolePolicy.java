package dev.jonoe.guardedsql.catalog;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Which tables and columns each role may read. Primary authorisation control; the warehouse
 * grants and RLS in data/sql/02_security.sql are the second layer. Mirrors api/app/rbac.py.
 */
public record RolePolicy(Role role, Map<String, Set<String>> columns, boolean canViewAdmin) {

    public static final Set<String> FINANCIAL_INVOICE_COLUMNS = Set.of("amount_gbp", "tax_gbp", "total_gbp");

    public Set<String> tables() {
        return columns.keySet();
    }

    public boolean allows(String table, String column) {
        return columns.getOrDefault(table, Set.of()).contains(column);
    }

    public boolean restricts(String table) {
        return columns.getOrDefault(table, Set.of()).size() < Catalog.TABLES.get(table).columns().size();
    }

    private static Set<String> all(String table) {
        return Set.copyOf(Catalog.TABLES.get(table).columnNames());
    }

    public static RolePolicy forRole(Role role) {
        return POLICIES.get(role);
    }

    private static final Map<Role, RolePolicy> POLICIES = Map.of(
            Role.VIEWER, new RolePolicy(Role.VIEWER, ordered(Map.of(
                    "vendors", all("vendors"), "projects", all("projects"))), false),
            Role.ANALYST, new RolePolicy(Role.ANALYST, ordered(Map.of(
                    "vendors", all("vendors"),
                    "projects", all("projects"),
                    "purchase_orders", all("purchase_orders"),
                    "deliveries", all("deliveries"),
                    "invoices", without(all("invoices"), FINANCIAL_INVOICE_COLUMNS))), false),
            Role.ADMIN, new RolePolicy(Role.ADMIN, ordered(Map.of(
                    "vendors", all("vendors"),
                    "projects", all("projects"),
                    "purchase_orders", all("purchase_orders"),
                    "deliveries", all("deliveries"),
                    "invoices", all("invoices"))), true));

    private static Set<String> without(Set<String> base, Set<String> remove) {
        Set<String> s = new HashSet<>(base);
        s.removeAll(remove);
        return Set.copyOf(s);
    }

    private static Map<String, Set<String>> ordered(Map<String, Set<String>> m) {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        for (String t : Catalog.TABLES.keySet().stream().sorted().toList()) {
            if (m.containsKey(t)) {
                out.put(t, m.get(t));
            }
        }
        return out;
    }
}
