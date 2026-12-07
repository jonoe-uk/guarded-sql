package dev.jonoe.guardedsql.catalog;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

public enum Role {
    VIEWER, ANALYST, ADMIN;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Highest known role among the token's roles. */
    public static Optional<Role> highest(List<String> roles) {
        Role best = null;
        for (String r : roles) {
            for (Role role : values()) {
                if (role.id().equals(r) && (best == null || role.ordinal() > best.ordinal())) {
                    best = role;
                }
            }
        }
        return Optional.ofNullable(best);
    }
}
