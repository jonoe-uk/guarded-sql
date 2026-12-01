package dev.jonoe.query.security;

import dev.jonoe.query.catalog.Role;
import dev.jonoe.query.catalog.RolePolicy;

public record Principal(String subject, Role role, String email) {
    public RolePolicy policy() {
        return RolePolicy.forRole(role);
    }
}
