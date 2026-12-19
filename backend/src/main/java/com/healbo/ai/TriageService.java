package com.healbo.ai;

import com.healbo.conversation.ConversationDocument;
import com.healbo.conversation.ConversationRepository;
import com.healbo.conversation.TriageSessionDocument;
import com.healbo.conversation.TriageSessionRepository;
import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.identity.CurrentUser;
import com.healbo.booking.EmergencyHoldService;
import com.healbo.support.HandoffTicketService;
import com.healbo.support.StaffHelpRequestDetector;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TriageService {
    private static final Logger logger = LoggerFactory.getLogger(TriageService.class);
    private static final double MINIMUM_CONFIDENCE = 0.55;
    private static final String PROMPT_VERSION = "healbo-triage-v1";
    private static final String LOW_CONFIDENCE_HUMAN_HELP = "LOW_CONFIDENCE_HUMAN_HELP";
    private static final String EXPLICIT_STAFF_REQUEST = "EXPLICIT_STAFF_REQUEST";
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
    private static final String HANDOFF_RECORDED =
        "已记录人工协助工单，但不保证会有人工回复，也不保证响应时间。";
    private static final String HANDOFF_STORAGE_FAILED = "暂时无法记录人工协助工单。";

    private final EmergencyRuleEngine rules;
    private final TriageAssistant assistant;
    private final DepartmentRepository departments;
    private final ConversationRepository conversations;
    private final TriageSessionRepository sessions;
    private final SensitiveDataSanitizer sanitizer;
    private final ModelCallLogger modelLogger;
    private final HandoffTicketService handoffTickets;
    private final EmergencyHoldService emergencyHolds;

    public TriageService(
            EmergencyRuleEngine rules,
            TriageAssistant assistant,
            DepartmentRepository departments,
            ConversationRepository conversations,
            TriageSessionRepository sessions,
            SensitiveDataSanitizer sanitizer,
            ModelCallLogger modelLogger,
            HandoffTicketService handoffTickets,
            EmergencyHoldService emergencyHolds
    ) {
        this.rules = rules;
        this.assistant = assistant;
        this.departments = departments;
        this.conversations = conversations;
        this.sessions = sessions;
        this.sanitizer = sanitizer;
        this.modelLogger = modelLogger;
        this.handoffTickets = handoffTickets;
        this.emergencyHolds = emergencyHolds;
    }

    public TriageResponse evaluate(String symptoms, String conversationId) {
        return evaluate(symptoms, conversationId, currentPatientId());
    }

    public TriageResponse evaluate(String symptoms, String conversationId, String patientId) {
        if (symptoms == null || symptoms.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Symptoms are required");
        }
        String traceId = TraceUtils.currentTraceId();
        Instant evaluationStartedAt = Instant.now();
        EmergencyRule emergency = rules.evaluate(symptoms);
        String linkedConversationId = conversationId;
        if (emergency.emergency()) {
            emergencyHolds.recordEmergency(patientId, "DETERMINISTIC_RULE");
            linkedConversationId = linkedConversationForEmergency(conversationId, patientId, traceId);
            String handoffMessage = null;
            if (StaffHelpRequestDetector.requestsStaffHelp(symptoms)) {
                handoffMessage = createHandoffBestEffort(patientId, linkedConversationId,
                    EXPLICIT_STAFF_REQUEST, traceId);
            }
            TriageResult result = emergencyResult(emergency.message(), 1.0);
            persistBestEffort(patientId, linkedConversationId, EMERGENCY_SUMMARY, result, "not-called", traceId);
            return new TriageResponse(result, handoffMessage);
        }

        validateConversationOwnership(conversationId, patientId);
        if (StaffHelpRequestDetector.requestsImmediateStaffHelp(symptoms)) {
            TriageResult result = new TriageResult(List.of(), "ROUTINE", List.of(), List.of(), 0.0, false);
            String handoffMessage = createHandoffBestEffort(patientId, linkedConversationId,
                EXPLICIT_STAFF_REQUEST, traceId);
            return new TriageResponse(result, handoffMessage);
        }

        String sanitized = sanitizer.sanitize(symptoms.trim());
        if (SensitiveDataSanitizer.AMBIGUOUS_NAME_REDACTION.equals(sanitized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请去掉姓名后重新提交症状");
        }
        if (sanitized.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Symptoms are required");
        }
        String availableDepartments = availableDepartments();
        String prompt = "你是 Healbo 科室分诊助手。仅根据症状和可用科室提供挂号建议，"
            + "不做诊断、处方或个体化检查建议。信息不足时降低置信度并列出缺失信息。\n"
            + "可用科室：\n" + availableDepartments + "\n症状：" + sanitized;
        String resolvedModelName = modelName();
        long startedAt = System.nanoTime();
        TriageResult raw;
        try {
            raw = assistant.evaluate(prompt, availableDepartments);
        } catch (RuntimeException exception) {
            modelLogger.log(patientId, traceId, "TRIAGE", resolvedModelName, PROMPT_VERSION,
                elapsedMs(startedAt), false, 0, null);
            throw new ModelCallException("Triage model call failed", exception);
        }
        modelLogger.log(patientId, traceId, "TRIAGE", resolvedModelName, PROMPT_VERSION,
            elapsedMs(startedAt), true, 0, null);
        TriageResult result = normalize(raw);
        String handoffMessage = null;
        boolean staffHelpRequested = StaffHelpRequestDetector.requestsStaffHelp(sanitized);
        if (staffHelpRequested) {
            String reason = result.confidence() < MINIMUM_CONFIDENCE
                ? LOW_CONFIDENCE_HUMAN_HELP : EXPLICIT_STAFF_REQUEST;
            handoffMessage = createHandoffBestEffort(patientId, conversationId, reason, traceId);
        }
        if (result.requiresEmergencyCare()) {
            emergencyHolds.recordEmergency(patientId, "MODEL_FLAG");
            persistBestEffort(patientId, conversationId, sanitized, result, resolvedModelName, traceId);
        } else {
            persist(patientId, conversationId, sanitized, result, resolvedModelName);
            if (!staffHelpRequested && result.confidence() >= MINIMUM_CONFIDENCE
                && !result.departmentIds().isEmpty()) {
                emergencyHolds.clearAfterSafeTriage(patientId, evaluationStartedAt);
            }
        }
        return new TriageResponse(result, handoffMessage);
    }

    private String linkedConversationForEmergency(String conversationId, String patientId, String traceId) {
        if (conversationId == null) {
            return null;
        }
        try {
            validateConversationOwnership(conversationId, patientId);
            return conversationId;
        } catch (RuntimeException exception) {
            logger.warn("event=emergency_conversation_linkage_failed traceId={} operation=TRIAGE",
                safeTrace(traceId));
            return null;
        }
    }

    private void validateConversationOwnership(String conversationId, String patientId) {
        if (conversationId == null) {
            return;
        }
        ConversationDocument conversation = conversations.findById(conversationId)
            .orElseThrow(() -> new NoSuchElementException("Conversation not found"));
        if (conversation.isRemoved() || patientId == null || !patientId.equals(conversation.getPatientId())) {
            throw new AccessDeniedException("Access denied");
        }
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
            if (validUrgency && !invalidDepartment) missingInformation.add("暂时无法确定科室，请尽快线下咨询医生。");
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

    private String createHandoffBestEffort(
            String patientId,
            String conversationId,
            String reason,
            String traceId
    ) {
        try {
            handoffTickets.create(patientId, conversationId, reason);
            return HANDOFF_RECORDED;
        } catch (RuntimeException exception) {
            logger.warn("handoff_ticket_failed traceId={} operation=TRIAGE", safeTrace(traceId));
            return HANDOFF_STORAGE_FAILED;
        }
    }

    private void persistBestEffort(
            String patientId,
            String conversationId,
            String sanitizedSummary,
            TriageResult result,
            String modelName,
            String traceId
    ) {
        try {
            persist(patientId, conversationId, sanitizedSummary, result, modelName);
        } catch (RuntimeException exception) {
            logger.warn("event=triage_persist_failed traceId={} operation=TRIAGE", safeTrace(traceId));
        }
    }

    private void persist(
            String patientId,
            String conversationId,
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

    private static String safeTrace(String traceId) {
        return traceId == null ? "unknown" : traceId.replaceAll("[^A-Za-z0-9._:-]", "_");
    }

    private static long elapsedMs(long startedAt) {
        return (System.nanoTime() - startedAt) / 1_000_000;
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
