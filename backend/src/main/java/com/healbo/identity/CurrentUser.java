package com.healbo.identity;

import java.util.Collection;
import java.util.Set;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

public final class CurrentUser implements UserDetails, org.springframework.security.core.CredentialsContainer {
    private final long sessionVersion;
    public long sessionVersion() { return sessionVersion; }
    private final String id;
    private final String username;
    private String password;
    @Override
    public void eraseCredentials() { password = null; }
    private final Set<String> roles;

    public CurrentUser(String id, String username, String password, Set<String> roles) {
        this(id, username, password, roles, 0);
    }

    public CurrentUser(String id, String username, String password, Set<String> roles, long sessionVersion) {
        this.sessionVersion = sessionVersion;
        this.id = id;
        this.username = username;
        this.password = password;
        this.roles = Set.copyOf(roles);
    }

    public String id() { return id; }
    public Set<String> roles() { return roles; }
    public String getUsername() { return username; }
    public String getPassword() { return password; }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return roles.stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList();
    }

    @Override
    public boolean isAccountNonExpired() { return true; }

    @Override
    public boolean isAccountNonLocked() { return true; }

    @Override
    public boolean isCredentialsNonExpired() { return true; }

    @Override
    public boolean isEnabled() { return true; }
}
