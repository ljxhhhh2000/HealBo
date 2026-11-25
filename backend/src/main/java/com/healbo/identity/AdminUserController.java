package com.healbo.identity;

import com.healbo.common.ApiError;
import com.healbo.common.ApiErrorWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/accounts")
public class AdminUserController {
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final ApiErrorWriter errorWriter;

    public AdminUserController(
            UserRepository users,
            PasswordEncoder passwordEncoder,
            ApiErrorWriter errorWriter
    ) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.errorWriter = errorWriter;
    }

    public record CreateAccountRequest(
        @NotBlank(message = "Username is required")
        @Size(min = 3, max = 50, message = "Username must be 3-50 characters")
        String username,

        @NotBlank(message = "Password is required")
        @Size(min = 8, message = "Password must be at least 8 characters")
        String password,

        @NotBlank(message = "Role is required")
        @Pattern(regexp = "PATIENT|ADMIN", message = "Role must be PATIENT or ADMIN")
        String role
    ) {
        public CreateAccountRequest(String username, String password, String role) {
            this.username = username == null ? null : username.trim();
            this.password = password;
            this.role = role;
        }
    }

    @GetMapping
    public List<AdminUserView> listAccounts() {
        return users.findAll().stream().map(AdminUserView::from).toList();
    }

    @PostMapping
    public ResponseEntity<?> createAccount(
            @Valid @RequestBody CreateAccountRequest request,
            HttpServletRequest servletRequest
    ) {
        String username = request.username();
        if (users.existsByUsername(username)) {
            return duplicateResponse(servletRequest);
        }

        UserDocument user = new UserDocument(
            username,
            passwordEncoder.encode(request.password()),
            Set.of(request.role())
        );
        try {
            UserDocument saved = users.save(user);
            return ResponseEntity.status(HttpStatus.CREATED).body(AdminUserView.from(saved));
        } catch (DataIntegrityViolationException exception) {
            if (!isDuplicateUsername(exception)) {
                throw exception;
            }
            return duplicateResponse(servletRequest);
        }
    }

    @PostMapping("/{id}/disable")
    public AdminUserView disableAccount(@PathVariable String id) {
        UserDocument user = users.findById(id)
            .orElseThrow(() -> new NoSuchElementException("User not found"));
        user.disable();
        return AdminUserView.from(users.save(user));
    }

    private ResponseEntity<ApiError> duplicateResponse(HttpServletRequest request) {
        return errorWriter.response(
            request,
            HttpStatus.CONFLICT,
            "DUPLICATE_RESOURCE",
            "Username already exists",
            null
        );
    }

    private boolean isDuplicateUsername(DataIntegrityViolationException exception) {
        Throwable cause = exception;
        while (cause != null) {
            String message = cause.getMessage();
            if (message != null) {
                String normalized = message.toLowerCase(Locale.ROOT);
                if (normalized.contains("duplicate key")
                        || normalized.contains("e11000")
                        || normalized.contains("username")) {
                    return true;
                }
            }
            cause = cause.getCause();
        }
        return false;
    }
}
