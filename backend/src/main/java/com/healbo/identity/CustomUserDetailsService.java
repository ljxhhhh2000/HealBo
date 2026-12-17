package com.healbo.identity;

import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class CustomUserDetailsService implements UserDetailsService {
    private final UserRepository users;

    public CustomUserDetailsService(UserRepository users) {
        this.users = users;
    }

    public boolean sessionValid(CurrentUser principal) {
        return users.findById(principal.id())
            .filter(user -> user.isEnabled() && user.getSessionVersion() == principal.sessionVersion())
            .isPresent();
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        UserDocument user = (AccountRules.phone(username) ? users.findByPhone(username) : users.findByUsername(username))
            .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        if (!user.isEnabled() || user.getRoles().size() != 1 || (AccountRules.phone(username) && !user.getRoles().contains("PATIENT"))) {
            throw new DisabledException("User is disabled");
        }
        return new CurrentUser(user.getId(), user.getUsername(), user.getPasswordHash(), user.getRoles(), user.getSessionVersion());
    }
}
