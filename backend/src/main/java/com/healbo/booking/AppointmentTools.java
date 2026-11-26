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

    public AppointmentTools(AppointmentService appointmentService) {
        this.appointmentService = appointmentService;
    }

    @Tool("查询可预约号源；不创建预约")
    public List<ScheduleView> querySchedules(Long departmentId, String date) {
        return appointmentService.queryBookableSchedules(departmentId, date);
    }

    @Tool("创建预约草案；不创建预约，也不返回确认令牌")
    public AppointmentDraftView createAppointmentDraft(Long scheduleId) {
        return AppointmentDraftView.from(appointmentService.preview(currentPatientId(), scheduleId));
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
