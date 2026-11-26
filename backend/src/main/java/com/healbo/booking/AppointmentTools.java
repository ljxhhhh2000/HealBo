package com.healbo.booking;

import com.healbo.identity.CurrentUser;
import dev.langchain4j.agent.tool.Tool;
import java.util.List;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class AppointmentTools {
    private final AppointmentService appointmentService;
    private final AuditService audit;

    public AppointmentTools(AppointmentService appointmentService, AuditService audit) {
        this.appointmentService = appointmentService;
        this.audit = audit;
    }

    @Tool("查询可预约号源；不创建预约")
    public List<ScheduleView> querySchedules(Long departmentId, String date) {
        try {
            List<ScheduleView> result = appointmentService.queryBookableSchedules(departmentId, date);
            audit.currentSuccess("TOOL_CALL", "SCHEDULE_QUERY", String.valueOf(departmentId),
                new AuditDetails(null, null, null, null, null, "querySchedules",
                    "SUCCESS", result.size(), null, null, null));
            return result;
        } catch (RuntimeException exception) {
            audit.currentFailure("TOOL_CALL", "SCHEDULE_QUERY", String.valueOf(departmentId),
                new AuditDetails(null, null, null, null, null, "querySchedules",
                    "FAILURE", null, null, null, null));
            throw exception;
        }
    }

    @Tool("创建预约草案；不创建预约，也不返回确认令牌")
    public AppointmentDraftView createAppointmentDraft(Long scheduleId) {
        try {
            AppointmentDraftView draft = AppointmentDraftView.from(
                appointmentService.preview(currentPatientId(), scheduleId));
            audit.currentSuccess("TOOL_CALL", "SCHEDULE", String.valueOf(scheduleId),
                new AuditDetails(null, null, null, null, null, "createAppointmentDraft",
                    "SUCCESS", null, null, null, scheduleId));
            return draft;
        } catch (RuntimeException exception) {
            audit.currentFailure("TOOL_CALL", "SCHEDULE", String.valueOf(scheduleId),
                new AuditDetails(null, null, null, null, null, "createAppointmentDraft",
                    "FAILURE", null, null, null, scheduleId));
            throw exception;
        }
    }

    private String currentPatientId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof CurrentUser currentUser)) {
            throw new AccessDeniedException("需要患者或管理员登录后才能操作预约");
        }
        if (currentUser.id() == null || currentUser.id().isBlank()) {
            throw new AccessDeniedException("当前用户 ID 无效");
        }
        if (!currentUser.roles().contains("PATIENT") && !currentUser.roles().contains("ADMIN")) {
            throw new AccessDeniedException("需要患者或管理员角色才能操作预约");
        }
        return currentUser.id();
    }
}
