package com.healbo.identity;

import java.util.Set;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("users")
public class UserDocument {
    @Id
    private String id;
    @Indexed(unique = true)
    private String username;
    @Indexed(unique = true, sparse = true)
    private String phone;
    @Version
    private Long version;
    private long sessionVersion;
    private String passwordHash;
    private Set<String> roles;
    private boolean enabled;

    protected UserDocument() {}

    public UserDocument(String username, String passwordHash, Set<String> roles) {
        if (roles.size() != 1) throw new IllegalArgumentException("Exactly one role required");
        this.username = username;
        this.phone = AccountRules.phone(username) ? username : null;
        this.passwordHash = passwordHash;
        this.roles = roles;
        this.enabled = true;
    }

    public String getId() { return id; }
    public String getUsername() { return username; }
    public String getPasswordHash() { return passwordHash; }
    public Set<String> getRoles() { return roles; }
    public boolean isEnabled() { return enabled; }
    public String getPhone() { return phone; }
    public String getEmail() { return username.equals(phone) ? null : username; }
    public long getSessionVersion() { return sessionVersion; }
    public void contacts(String email, String phone) {
        if (email == null && phone == null) throw AccountRules.invalid("至少保留一种登录方式");
        this.username = email == null ? phone : email;
        this.phone = phone;
    }
    public void password(String hash) { passwordHash = hash; sessionVersion++; }
    public void enable() { enabled = true; }
    public void disable() { enabled = false; sessionVersion++; }
}
