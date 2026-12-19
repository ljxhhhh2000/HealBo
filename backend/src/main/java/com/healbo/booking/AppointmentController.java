package com.healbo.booking;

import com.healbo.common.ApiErrorWriter;
import com.healbo.identity.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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
    private final CancellationService cancellations;

    private final org.springframework.context.ApplicationEventPublisher events;

    public record ConfirmedFromChat(String conversationId, AppointmentView appointment) {}

    public AppointmentController(AppointmentService appointments, CancellationService cancellations,
            org.springframework.context.ApplicationEventPublisher events) {
        this.events = events;
        this.appointments = appointments;
        this.cancellations = cancellations;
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
        var confirmed = appointments.create(
            currentUserId(authentication), request.previewToken(), idempotencyKey,
            traceId(servletRequest));
        if (request.conversationId() != null && !request.conversationId().isBlank()) {
            events.publishEvent(new ConfirmedFromChat(request.conversationId(), confirmed));
        }
        return confirmed;
    }

    @GetMapping("/me/appointments")
    public List<AppointmentView> list(Authentication authentication) {
        return appointments.list(currentUserId(authentication));
    }

    @GetMapping("/me/appointments/{id}")
    public AppointmentView detail(@PathVariable Long id, Authentication authentication) {
        return appointments.get(currentUserId(authentication), id);
    }

    @PostMapping("/me/appointments/{id}/cancel")
    public AppointmentView cancel(
            @PathVariable Long id,
            @RequestHeader(name = "Idempotency-Key") @NotBlank @Size(max = 100)
            String idempotencyKey,
            Authentication authentication,
            HttpServletRequest servletRequest
    ) {
        return cancellations.cancel(
            currentUserId(authentication), id, idempotencyKey, traceId(servletRequest));
    }

    private static String currentUserId(Authentication authentication) {
        return ((CurrentUser) authentication.getPrincipal()).id();
    }

    private static String traceId(HttpServletRequest request) {
        String traceId = request.getHeader(ApiErrorWriter.TRACE_HEADER);
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString();
            request.setAttribute(ApiErrorWriter.TRACE_HEADER, traceId);
        }
        if (traceId.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "追踪 ID 不能超过 100 个字符");
        }
        return traceId;
    }
}
