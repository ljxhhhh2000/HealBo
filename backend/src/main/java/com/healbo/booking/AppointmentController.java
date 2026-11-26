package com.healbo.booking;

import com.healbo.common.ApiErrorWriter;
import com.healbo.identity.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
@PreAuthorize("hasAnyRole('PATIENT', 'ADMIN')")
public class AppointmentController {
    private final AppointmentService appointments;

    public AppointmentController(AppointmentService appointments) {
        this.appointments = appointments;
    }

    @PostMapping("/appointments/preview")
    public AppointmentPreview preview(
            @RequestParam Long scheduleId,
            Authentication authentication
    ) {
        return appointments.preview(currentUserId(authentication), scheduleId);
    }

    @PostMapping("/me/appointments")
    public AppointmentView create(
            @Valid @RequestBody CreateAppointmentRequest request,
            @RequestHeader(name = "Idempotency-Key") @NotBlank @Size(max = 100)
            String idempotencyKey,
            Authentication authentication,
            HttpServletRequest servletRequest
    ) {
        return appointments.create(
            currentUserId(authentication), request.previewToken(), idempotencyKey,
            traceId(servletRequest));
    }

    private static String currentUserId(Authentication authentication) {
        return ((CurrentUser) authentication.getPrincipal()).id();
    }

    private static String traceId(HttpServletRequest request) {
        String traceId = request.getHeader(ApiErrorWriter.TRACE_HEADER);
        if (traceId == null || traceId.isBlank()) {
            return UUID.randomUUID().toString();
        }
        if (traceId.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "追踪 ID 不能超过 100 个字符");
        }
        return traceId;
    }
}
