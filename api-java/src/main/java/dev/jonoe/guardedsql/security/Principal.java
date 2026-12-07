package dev.jonoe.guardedsql.security;

import dev.jonoe.guardedsql.catalog.Role;
import dev.jonoe.guardedsql.catalog.RolePolicy;

public record Principal(String subject, Role role, String email) {
    public RolePolicy policy() {
        return RolePolicy.forRole(role);
    }
}
