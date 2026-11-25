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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TriageService {
    private static final Logger logger = LoggerFactory.getLogger(TriageService.class);
    private static final double MINIMUM_CONFIDENCE = 0.55;
    private static final String EMERGENCY_SUMMARY = "[紧急症状，原文未保存]";
    private static final String CONSERVATIVE_GUIDANCE =
        "目前无法确定唯一挂号科室，请补充主要不适、持续时间和严重程度，并尽快线下咨询医生。";
    private static final String MISSING_INFORMATION_PROMPT =
        "请补充症状持续时间、严重程度和伴随症状。";
    private static final String INVALID_URGENCY_GUIDANCE =
        "暂时无法判断紧急程度，请尽快线下咨询医生。";
    private static final String INVALID_DEPARTMENT_GUIDANCE =
        "暂未找到合适的挂号科室，请补充信息并线下确认。";
    private static final String DEPARTMENT_REASON_TEMPLATE =
        "根据你描述的症状，建议优先考虑%s；本结果仅供参考。";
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
            TriageResult result = emergencyResult(emergency.message(), 1.0);
            persistBestEffort(patientId, conversationId, EMERGENCY_SUMMARY, result, "not-called");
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
        String resolvedModelName = modelName();
        if (result.requiresEmergencyCare()) {
            persistBestEffort(patientId, conversationId, sanitized, result, resolvedModelName);
        } else {
            persist(patientId, conversationId, sanitized, result, resolvedModelName);
        }
        return result;
    }

    private TriageResult normalize(TriageResult raw) {
        if (raw == null) {
            return new TriageResult(List.of(), "ROUTINE", List.of(),
                List.of(CONSERVATIVE_GUIDANCE), 0.0, false);
        }

        double confidence = clampConfidence(raw.confidence());
        String urgency = raw.urgency() == null ? "" : raw.urgency().trim().toUpperCase();
        boolean validUrgency = Set.of("EMERGENCY", "URGENT", "ROUTINE").contains(urgency);
        boolean requiresEmergencyCare = raw.requiresEmergencyCare() || "EMERGENCY".equals(urgency);

        if (requiresEmergencyCare) {
            return emergencyResult(EMERGENCY_GUIDANCE, confidence);
        }

        List<String> missingInformation = new ArrayList<>();
        List<Long> validDepartmentIds = new ArrayList<>();
        List<String> validDepartmentNames = new ArrayList<>();
        boolean invalidDepartment = false;
        if (raw.departmentIds() != null) {
            for (Long departmentId : new LinkedHashSet<>(raw.departmentIds())) {
                if (departmentId == null) {
                    invalidDepartment = true;
                    continue;
                }
                Optional<Department> department = departments.findById(departmentId);
                if (department.isPresent() && department.get().isActive()) {
                    String name = department.get().getName();
                    if (name == null || name.isBlank()) {
                        invalidDepartment = true;
                        continue;
                    }
                    validDepartmentIds.add(departmentId);
                    validDepartmentNames.add(name.strip());
                } else {
                    invalidDepartment = true;
                }
            }
        }

        if (!validUrgency) {
            urgency = "ROUTINE";
            confidence = 0.0;
            missingInformation.add(INVALID_URGENCY_GUIDANCE);
        }
        if (invalidDepartment) {
            missingInformation.add(INVALID_DEPARTMENT_GUIDANCE);
        }
        if (confidence < MINIMUM_CONFIDENCE) {
            validDepartmentIds.clear();
            validDepartmentNames.clear();
            missingInformation.add(MISSING_INFORMATION_PROMPT);
        } else if (validDepartmentIds.isEmpty() && !invalidDepartment) {
            missingInformation.add(CONSERVATIVE_GUIDANCE);
        }

        return new TriageResult(
            List.copyOf(validDepartmentIds),
            urgency,
            departmentReason(validDepartmentNames),
            List.copyOf(missingInformation),
            confidence,
            false
        );
    }

    private static TriageResult emergencyResult(String reason, double confidence) {
        return new TriageResult(List.of(), "EMERGENCY", List.of(reason), List.of(),
            clampConfidence(confidence), true);
    }

    private static List<String> departmentReason(List<String> departmentNames) {
        if (departmentNames.isEmpty()) {
            return List.of();
        }
        return List.of(DEPARTMENT_REASON_TEMPLATE.formatted(String.join("、", departmentNames)));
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

    private void persistBestEffort(
            String patientId,
            Long conversationId,
            String sanitizedSummary,
            TriageResult result,
            String modelName
    ) {
        try {
            persist(patientId, conversationId, sanitizedSummary, result, modelName);
        } catch (RuntimeException exception) {
            logger.warn("Could not persist emergency triage session; returning emergency guidance", exception);
        }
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

    private static String currentPatientId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof CurrentUser user) {
            return user.id();
        }
        return null;
    }
}
