package com.healbo.ai;

import com.healbo.conversation.TriageSessionDocument;
import com.healbo.conversation.TriageSessionRepository;
import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.identity.CurrentUser;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TriageService {
    private static final double MINIMUM_CONFIDENCE = 0.55;
    private static final String EMERGENCY_SUMMARY = "[紧急症状，原文未保存]";
    private static final String CONSERVATIVE_GUIDANCE =
        "目前无法确定唯一挂号科室，请补充主要不适、持续时间和严重程度，并尽快线下咨询医生。";
    private static final String EMERGENCY_GUIDANCE =
        "检测到可能危及生命的症状，请立即拨打 120 或前往急诊，不要继续自助挂号。";

    private final EmergencyRuleEngine rules;
    private final TriageAssistant assistant;
    private final DepartmentRepository departments;
    private final TriageSessionRepository sessions;
    private final SensitiveDataSanitizer sanitizer;

    public TriageService(
            EmergencyRuleEngine rules,
            TriageAssistant assistant,
            DepartmentRepository departments,
            TriageSessionRepository sessions,
            SensitiveDataSanitizer sanitizer
    ) {
        this.rules = rules;
        this.assistant = assistant;
        this.departments = departments;
        this.sessions = sessions;
        this.sanitizer = sanitizer;
    }

    public TriageResult evaluate(String symptoms, Long conversationId) {
        return evaluate(symptoms, conversationId, currentPatientId());
    }

    public TriageResult evaluate(String symptoms, Long conversationId, String patientId) {
        if (symptoms == null || symptoms.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Symptoms are required");
        }

        EmergencyRule emergency = rules.evaluate(symptoms);
        if (emergency.emergency()) {
            TriageResult result = emergencyResult(emergency.message(), List.of(), List.of(), 1.0);
            persist(patientId, conversationId, EMERGENCY_SUMMARY, result, "not-called");
            return result;
        }

        String sanitized = sanitizer.sanitize(symptoms.trim());
        if (sanitized.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Symptoms are required");
        }
        String availableDepartments = availableDepartments();
        String prompt = "你是 Healbo 科室分诊助手。仅根据症状和可用科室提供挂号建议，"
            + "不做诊断、处方或个体化检查建议。信息不足时降低置信度并列出缺失信息。\n"
            + "可用科室：\n" + availableDepartments + "\n症状：" + sanitized;
        TriageResult result = normalize(assistant.evaluate(prompt, availableDepartments));
        persist(patientId, conversationId, sanitized, result, modelName());
        return result;
    }

    private TriageResult normalize(TriageResult raw) {
        if (raw == null) {
            return new TriageResult(List.of(), "ROUTINE", List.of(),
                List.of(CONSERVATIVE_GUIDANCE), 0.0, false);
        }

        double confidence = clampConfidence(raw.confidence());
        List<String> reasons = cleanStrings(raw.reasons());
        List<String> missingInformation = cleanStrings(raw.missingInformation());
        String urgency = raw.urgency() == null ? "" : raw.urgency().trim().toUpperCase();
        boolean validUrgency = Set.of("EMERGENCY", "URGENT", "ROUTINE").contains(urgency);
        boolean requiresEmergencyCare = raw.requiresEmergencyCare() || "EMERGENCY".equals(urgency);

        if (requiresEmergencyCare) {
            return emergencyResult(EMERGENCY_GUIDANCE, reasons, missingInformation, confidence);
        }

        List<Long> validDepartmentIds = new ArrayList<>();
        boolean invalidDepartment = false;
        if (raw.departmentIds() != null) {
            for (Long departmentId : new LinkedHashSet<>(raw.departmentIds())) {
                if (departmentId == null) {
                    invalidDepartment = true;
                    continue;
                }
                Optional<Department> department = departments.findById(departmentId);
                if (department.isPresent() && department.get().isActive()) {
                    validDepartmentIds.add(departmentId);
                } else {
                    invalidDepartment = true;
                }
            }
        }

        if (!validUrgency) {
            urgency = "ROUTINE";
            confidence = 0.0;
            missingInformation.add("模型返回的紧急程度无效，已按普通咨询处理，请线下确认。");
        }
        if (invalidDepartment) {
            missingInformation.add("模型建议的部分科室不存在或已停用，请补充信息并重新确认。");
        }
        if (confidence < MINIMUM_CONFIDENCE) {
            validDepartmentIds.clear();
            missingInformation.add(CONSERVATIVE_GUIDANCE);
        } else if (validDepartmentIds.isEmpty()) {
            missingInformation.add(CONSERVATIVE_GUIDANCE);
        }

        return new TriageResult(
            List.copyOf(validDepartmentIds),
            urgency,
            List.copyOf(reasons),
            List.copyOf(missingInformation),
            confidence,
            false
        );
    }

    private static TriageResult emergencyResult(
            String reason,
            List<String> reasons,
            List<String> missingInformation,
            double confidence
    ) {
        List<String> emergencyReasons = new ArrayList<>();
        emergencyReasons.add(reason);
        emergencyReasons.addAll(reasons);
        return new TriageResult(List.of(), "EMERGENCY", List.copyOf(emergencyReasons),
            List.copyOf(missingInformation), clampConfidence(confidence), true);
    }

    private String availableDepartments() {
        List<Department> activeDepartments = departments.findAllByActiveTrueOrderByNameAsc();
        if (activeDepartments == null || activeDepartments.isEmpty()) {
            return "暂无可用科室";
        }
        return activeDepartments.stream()
            .map(department -> department.getId() + ":" + department.getName())
            .collect(Collectors.joining("\n", "- ", ""));
    }

    private void persist(
            String patientId,
            Long conversationId,
            String sanitizedSummary,
            TriageResult result,
            String modelName
    ) {
        sessions.save(new TriageSessionDocument(
            patientId, conversationId, sanitizedSummary, result, EmergencyRuleEngine.VERSION, modelName));
    }

    private String modelName() {
        String modelName = assistant.modelName();
        return modelName == null || modelName.isBlank() ? "unknown" : modelName;
    }

    private static double clampConfidence(double confidence) {
        if (!Double.isFinite(confidence)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, confidence));
    }

    private static List<String> cleanStrings(List<String> values) {
        if (values == null) {
            return new ArrayList<>();
        }
        return values.stream()
            .filter(value -> value != null && !value.isBlank())
            .map(String::trim)
            .distinct()
            .collect(Collectors.toCollection(ArrayList::new));
    }

    private static String currentPatientId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof CurrentUser user) {
            return user.id();
        }
        return null;
    }
}
