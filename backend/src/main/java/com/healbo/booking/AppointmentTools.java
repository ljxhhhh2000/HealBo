package com.healbo.booking;

import com.healbo.ai.TraceUtils;
import com.healbo.identity.CurrentUser;
import dev.langchain4j.agent.tool.Tool;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class AppointmentTools {
    private final AppointmentService appointmentService;
    private final CancellationService cancellationService;

    public AppointmentTools(AppointmentService appointmentService) {
        this(appointmentService, null);
    }

    @Autowired
    public AppointmentTools(
            AppointmentService appointmentService,
            CancellationService cancellationService
    ) {
        this.appointmentService = appointmentService;
        this.cancellationService = cancellationService;
    }

    @Tool("查询可预约号源；不创建预约")
    public List<ScheduleView> querySchedules(Long departmentId, String date) {
        return appointmentService.queryBookableSchedules(departmentId, date);
    }

    @Tool("创建预约草案；只有患者看到草案并确认后才能提交")
    public AppointmentPreview createAppointmentDraft(Long scheduleId) {
        return appointmentService.preview(currentPatientId(), scheduleId);
    }

    @Tool("提交患者已经明确确认的预约；必须提供有效预览令牌和幂等键")
    public AppointmentView submitConfirmedAppointment(
            String previewToken,
            String idempotencyKey
    ) {
        requirePreviewToken(previewToken);
        requireIdempotencyKey(idempotencyKey);
        return appointmentService.create(
            currentPatientId(), previewToken, idempotencyKey, TraceUtils.currentTraceId());
    }

    @Tool("取消患者已经明确确认的预约；必须提供幂等键")
    public AppointmentView cancelConfirmedAppointment(
            Long appointmentId,
            String idempotencyKey
    ) {
        if (appointmentId == null || appointmentId <= 0) {
            throw new IllegalArgumentException("预约 ID 必须为正数");
        }
        requireIdempotencyKey(idempotencyKey);
        if (cancellationService == null) {
            throw new IllegalStateException("取消服务未配置");
        }
        return cancellationService.cancel(
            currentPatientId(), appointmentId, idempotencyKey, TraceUtils.currentTraceId());
    }

    private static void requirePreviewToken(String previewToken) {
        if (previewToken == null || previewToken.isBlank()) {
            throw new IllegalArgumentException("缺少患者确认令牌");
        }
    }

    private static void requireIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("缺少幂等键");
        }
    }

    private String currentPatientId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof CurrentUser)) {
            throw new AccessDeniedException("需要患者登录后才能操作预约");
        }
        return ((CurrentUser) authentication.getPrincipal()).id();
    }
}
