package com.healbo.identity;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

public class SessionActivityFilter extends OncePerRequestFilter {
    public static final String LAST_ACTION = "healbo.lastAction";
    private static final long IDLE_LIMIT = Duration.ofMinutes(30).toMillis();
    private final CustomUserDetailsService users;

    public SessionActivityFilter(CustomUserDetailsService users) { this.users = users; }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        var session = request.getSession(false);
        if (session == null || auth == null || !(auth.getPrincipal() instanceof CurrentUser user)) {
            chain.doFilter(request, response);
            return;
        }
        long now = System.currentTimeMillis();
        Long last = (Long) session.getAttribute(LAST_ACTION);
        if (last == null || now - last >= IDLE_LIMIT || !users.sessionValid(user)) {
            session.invalidate();
            SecurityContextHolder.clearContext();
        }
        chain.doFilter(request, response);
        if (response.getStatus() < 400 && "1".equals(request.getHeader("X-User-Action"))
                && !request.getServletPath().equals("/api/auth/csrf") && request.getSession(false) == session) {
            synchronized (session) {
                Long previous = (Long) session.getAttribute(LAST_ACTION);
                if (previous != null && now > previous) session.setAttribute(LAST_ACTION, now);
            }
        }
    }
}
