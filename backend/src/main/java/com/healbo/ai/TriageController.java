package com.healbo.ai;

import com.healbo.identity.CurrentUser;
import com.healbo.security.AiRateLimiter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/triage")
public class TriageController {
    private final TriageService triageService;
    private final AiRateLimiter rateLimiter;
    private final EmergencyRuleEngine rules;

    public TriageController(TriageService triageService, AiRateLimiter rateLimiter, EmergencyRuleEngine rules) {
        this.triageService = triageService;
        this.rateLimiter = rateLimiter;
        this.rules = rules;
    }

    public record EvaluateRequest(@NotBlank String symptoms, String conversationId) {}

    @PostMapping("/evaluate")
    public TriageResponse evaluate(@Valid @RequestBody EvaluateRequest request, Authentication authentication) {
        String patientId = patientId(authentication);
        boolean emergency = rules.evaluate(request.symptoms()).emergency();
        if (!emergency && !rateLimiter.tryAcquire(patientId)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded");
        }
        return triageService.evaluate(request.symptoms(), request.conversationId(), patientId);
    }

    private static String patientId(Authentication authentication) {
        CurrentUser user = authentication != null && authentication.getPrincipal() instanceof CurrentUser
            ? (CurrentUser) authentication.getPrincipal() : null;
        if (user == null || user.id() == null || user.id().isBlank()) {
            throw new AccessDeniedException("Authentication required");
        }
        return user.id();
    }
}
