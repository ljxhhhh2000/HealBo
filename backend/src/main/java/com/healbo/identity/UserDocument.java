package com.healbo.identity;

import java.util.Set;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("users")
public class UserDocument {
    @Id
    private String id;
    @Indexed(unique = true)
    private String username;
    private String passwordHash;
    private Set<String> roles;
    private boolean enabled;

    protected UserDocument() {}

    public UserDocument(String username, String passwordHash, Set<String> roles) {
        this.username = username;
        this.passwordHash = passwordHash;
        this.roles = roles;
        this.enabled = true;
    }

    public String getId() { return id; }
    public String getUsername() { return username; }
    public String getPasswordHash() { return passwordHash; }
    public Set<String> getRoles() { return roles; }
    public boolean isEnabled() { return enabled; }
    public void disable() { this.enabled = false; }
}
