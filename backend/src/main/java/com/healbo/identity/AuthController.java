package com.healbo.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class AuthController {
    private final AuthenticationManager authenticationManager;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final LoginAttempts attempts;

    public AuthController(AuthenticationManager authenticationManager, UserRepository users,
                          PasswordEncoder encoder, LoginAttempts attempts) {
        this.attempts = attempts;
        this.users = users;
        this.encoder = encoder;
        this.authenticationManager = authenticationManager;
    }

    public record LoginRequest(String username, String password) {}

    public record CurrentUserView(String id, String username, Set<String> roles) {}

    public record CsrfTokenView(String token) {}

    @PostMapping("/api/auth/login")
    public CurrentUserView login(@RequestBody LoginRequest request, HttpServletRequest servletRequest) {
        Authentication authentication = attempts.authenticate(request.username(), () ->
            authenticationManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(
                request.username(), request.password())));
        return startSession(authentication, servletRequest);
    }

    @PostMapping("/api/auth/register")
    public CurrentUserView register(@RequestBody LoginRequest request, HttpServletRequest servletRequest) {
        if (!AccountRules.email(request.username()) && !AccountRules.phone(request.username())) {
            throw AccountRules.invalid("请输入邮箱或 +86 手机号");
        }
        AccountRules.checkPassword(request.password());
        UserDocument user = saveAccount(new UserDocument(request.username(),
            encoder.encode(request.password()), Set.of("PATIENT")));
        return startSession(user, servletRequest);
    }

    public record PasswordChange(String currentPassword, String newPassword) {}
    public record ContactChange(String currentPassword, String kind, String value) {}
    public record Contacts(String email, String phone) {}

    @GetMapping("/api/account/contact")
    public Contacts contacts(Authentication auth) {
        UserDocument user = account(auth);
        return new Contacts(user.getEmail(), user.getPhone());
    }

    @PostMapping("/api/account/contact")
    public CurrentUserView contact(@RequestBody ContactChange change, Authentication auth, HttpServletRequest request) {
        UserDocument user = confirmed(auth, change.currentPassword());
        String value = change.value();
        if ("email".equals(change.kind()) && (value == null || AccountRules.email(value))) {
            user.contacts(value, user.getPhone());
        } else if ("phone".equals(change.kind()) && (value == null || AccountRules.phone(value))) {
            user.contacts(user.getEmail(), value);
        } else {
            throw AccountRules.invalid("联系方式格式有误");
        }
        return startSession(saveAccount(user), request);
    }

    @PostMapping("/api/account/password")
    public CurrentUserView password(@RequestBody PasswordChange change, Authentication auth, HttpServletRequest request) {
        UserDocument user = confirmed(auth, change.currentPassword());
        AccountRules.checkPassword(change.newPassword());
        user.password(encoder.encode(change.newPassword()));
        return startSession(saveAccount(user), request);
    }

    private UserDocument saveAccount(UserDocument user) {
        try {
            return users.save(user);
        } catch (DuplicateKeyException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该联系方式已被使用");
        }
    }

    private UserDocument account(Authentication auth) {
        return users.findById(((CurrentUser) auth.getPrincipal()).id()).orElseThrow();
    }

    private UserDocument confirmed(Authentication auth, String password) {
        UserDocument user = account(auth);
        if (!user.isEnabled() || user.getSessionVersion() != ((CurrentUser) auth.getPrincipal()).sessionVersion()
                || password == null || !encoder.matches(password, user.getPasswordHash())) {
            throw AccountRules.invalid("当前密码错误");
        }
        return user;
    }

    private CurrentUserView startSession(UserDocument user, HttpServletRequest request) {
        CurrentUser principal = new CurrentUser(user.getId(), user.getUsername(), null, user.getRoles(),
            user.getSessionVersion());
        return startSession(UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()), request);
    }

    private CurrentUserView startSession(Authentication authentication, HttpServletRequest servletRequest) {
        HttpSession session = servletRequest.getSession();
        servletRequest.changeSessionId();
        session.setAttribute(SessionActivityFilter.LAST_ACTION, System.currentTimeMillis());

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);

        return currentUserView(authentication);
    }

    @PostMapping("/api/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request) {
        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
    }

    @GetMapping("/api/auth/csrf")
    public CsrfTokenView csrf(CsrfToken token) {
        return new CsrfTokenView(token.getToken());
    }

    @GetMapping("/api/me")
    public CurrentUserView me(Authentication authentication) {
        UserDocument user = account(authentication);
        return new CurrentUserView(user.getId(), user.getUsername(), user.getRoles());
    }

    private CurrentUserView currentUserView(Authentication authentication) {
        CurrentUser user = (CurrentUser) authentication.getPrincipal();
        return new CurrentUserView(user.id(), user.getUsername(), user.roles());
    }
}
