package com.healbo.identity;

import java.util.Set;

public record AdminUserView(String id, String username, Set<String> roles, boolean enabled) {
    public static AdminUserView from(UserDocument user) {
        return new AdminUserView(
            user.getId(),
            user.getUsername(),
            Set.copyOf(user.getRoles()),
            user.isEnabled()
        );
    }
}
