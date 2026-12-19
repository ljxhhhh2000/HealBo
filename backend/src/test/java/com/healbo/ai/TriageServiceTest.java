package com.healbo.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.healbo.conversation.ConversationDocument;
import com.healbo.conversation.ConversationRepository;
import com.healbo.conversation.TriageSessionDocument;
import com.healbo.conversation.TriageSessionRepository;
import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.booking.BookingSafetyService;
import com.healbo.booking.EmergencyHold;
import com.healbo.booking.EmergencyHoldRepository;
import com.healbo.booking.EmergencyHoldService;
import com.healbo.support.HandoffTicketService;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(OutputCaptureExtension.class)
class TriageServiceTest {
    private static final String PHONE = "13800138000";
    private static final String PATIENT_ID = "synthetic-patient-1";

    private final DepartmentRepository departments = mock(DepartmentRepository.class);
    private final ConversationRepository conversations = mock(ConversationRepository.class);
    private final TriageSessionRepository sessions = mock(TriageSessionRepository.class);
    private final ModelCallLogger modelLogger = mock(ModelCallLogger.class);
    private final HandoffTicketService handoffTickets = mock(HandoffTicketService.class);
    private final EmergencyHoldService holds = mock(EmergencyHoldService.class);

    @AfterEach
    void clearTrace() {
        MDC.remove("traceId");
    }

    @Test
    void rejectsAnotherPatientsConversationBeforeCreatingAnyRecords() {
        TriageAssistant assistant = mock(TriageAssistant.class);
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());
        ConversationDocument otherPatientsConversation = conversation("synthetic-patient-2");
        when(conversations.findById("42")).thenReturn(Optional.of(otherPatientsConversation));

        assertThatThrownBy(() -> service.evaluate("轻微咳嗽，请帮我联系人工", "42", PATIENT_ID))
            .isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(assistant, departments, sessions, handoffTickets);
    }

    @Test
    void rejectsNonexistentConversationBeforeCreatingAnyRecords() {
        TriageAssistant assistant = mock(TriageAssistant.class);
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());
        when(conversations.findById("42")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.evaluate("轻微咳嗽，请帮我联系人工", "42", PATIENT_ID))
            .isInstanceOf(NoSuchElementException.class);

        verifyNoInteractions(assistant, departments, sessions, handoffTickets);
    }

    @Test
    void nonEmergencyConversationRepositoryFailureRemainsStrict() {
        TriageAssistant assistant = mock(TriageAssistant.class);
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());
        when(conversations.findById("42")).thenThrow(new IllegalStateException("Mongo unavailable"));

        assertThatThrownBy(() -> service.evaluate("轻微咳嗽，请帮我联系人工", "42", PATIENT_ID))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Mongo unavailable");

        verifyNoInteractions(assistant, departments, sessions, handoffTickets);
    }

    @Test
    void emergencyHandoffAcknowledgesRecordedTicketWithoutPromisingResponseTime() {
        TriageService service = service(new EmergencyRuleEngine(), mock(TriageAssistant.class),
            new SensitiveDataSanitizer());

        TriageResponse response = service.evaluate("胸痛并且呼吸困难，请帮我联系人工", "42", PATIENT_ID);

        assertThat(response.result().requiresEmergencyCare()).isTrue();
        assertThat(response.handoffMessage()).isEqualTo(
            "已记录人工协助工单，但不保证会有人工回复，也不保证响应时间。");
        verify(handoffTickets).create(PATIENT_ID, "42", "EXPLICIT_STAFF_REQUEST");
    }

    @ParameterizedTest
    @ValueSource(strings = {"我需要人工帮助", "转人工"})
    void explicitStaffHelpBeforeModelReturnsSafeNoDepartmentResultAndOneTicket(String symptoms) {
        TriageAssistant assistant = mock(TriageAssistant.class);
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());

        TriageResponse response = service.evaluate(symptoms, "42", PATIENT_ID);

        assertThat(response.result()).isEqualTo(new TriageResult(
            List.of(), "ROUTINE", List.of(), List.of(), 0.0, false));
        assertThat(response.handoffMessage()).isEqualTo(
            "已记录人工协助工单，但不保证会有人工回复，也不保证响应时间。");
        verifyNoInteractions(assistant, departments, sessions, modelLogger);
        verify(conversations).findById("42");
        verify(handoffTickets).create(PATIENT_ID, "42", "EXPLICIT_STAFF_REQUEST");
    }

    @Test
    void mongoHexConversationIdIsPreservedInOwnershipHandoffAndSessionLinkage() {
        TriageService service = service(new EmergencyRuleEngine(), mock(TriageAssistant.class),
            new SensitiveDataSanitizer());
        String conversationId = "507f1f77bcf86cd799439011";

        TriageResponse response = service.evaluate("胸痛并且呼吸困难，请帮我联系人工", conversationId, PATIENT_ID);

        assertThat(response.result().requiresEmergencyCare()).isTrue();
        verify(conversations).findById(conversationId);
        verify(handoffTickets).create(PATIENT_ID, conversationId, "EXPLICIT_STAFF_REQUEST");
        assertThat(savedSession().getConversationId()).isEqualTo(conversationId);
    }

    @Test
    void conversationRepositoryFailureDoesNotSuppressEmergencyGuidanceOrLinkRecords() {
        TriageAssistant assistant = mock(TriageAssistant.class);
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());
        when(conversations.findById("42")).thenThrow(new IllegalStateException("Mongo unavailable"));

        TriageResponse response = service.evaluate("胸痛并且呼吸困难，请帮我联系人工", "42", PATIENT_ID);

        assertThat(response.result().requiresEmergencyCare()).isTrue();
        assertThat(response.result().departmentIds()).isEmpty();
        assertThat(response.result().reasons()).containsExactly(
            "检测到可能危及生命的症状，请立即拨打 120 或前往急诊，不要继续自助挂号。");
        assertThat(response.handoffMessage()).isEqualTo(
            "已记录人工协助工单，但不保证会有人工回复，也不保证响应时间。");
        verifyNoInteractions(assistant, departments);
        verify(handoffTickets).create(PATIENT_ID, null, "EXPLICIT_STAFF_REQUEST");
        TriageSessionDocument saved = savedSession();
        assertThat(saved.getConversationId()).isNull();
        assertThat(saved.getPatientId()).isEqualTo(PATIENT_ID);
        assertThat(saved.getSanitizedSummary()).isEqualTo("[紧急症状，原文未保存]");
    }

    @Test
    void crossPatientEmergencyDoesNotLinkConversationOrSuppressGuidance() {
        TriageAssistant assistant = mock(TriageAssistant.class);
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());
        ConversationDocument otherPatientsConversation = conversation("synthetic-patient-2");
        when(conversations.findById("42")).thenReturn(Optional.of(otherPatientsConversation));

        TriageResponse response = service.evaluate("胸痛并且呼吸困难，请帮我联系人工", "42", PATIENT_ID);

        assertThat(response.result().requiresEmergencyCare()).isTrue();
        assertThat(response.result().reasons()).containsExactly(
            "检测到可能危及生命的症状，请立即拨打 120 或前往急诊，不要继续自助挂号。");
        assertThat(response.handoffMessage()).isEqualTo(
            "已记录人工协助工单，但不保证会有人工回复，也不保证响应时间。");
        verifyNoInteractions(assistant, departments);
        verify(handoffTickets).create(PATIENT_ID, null, "EXPLICIT_STAFF_REQUEST");
        assertThat(savedSession().getConversationId()).isNull();
    }

    @Test
    void nonexistentEmergencyConversationDoesNotLinkRecordsOrSuppressGuidance() {
        TriageAssistant assistant = mock(TriageAssistant.class);
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());
        when(conversations.findById("42")).thenReturn(Optional.empty());

        TriageResponse response = service.evaluate("胸痛并且呼吸困难，请帮我联系人工", "42", PATIENT_ID);

        assertThat(response.result().requiresEmergencyCare()).isTrue();
        assertThat(response.result().reasons()).containsExactly(
            "检测到可能危及生命的症状，请立即拨打 120 或前往急诊，不要继续自助挂号。");
        verifyNoInteractions(assistant, departments);
        verify(handoffTickets).create(PATIENT_ID, null, "EXPLICIT_STAFF_REQUEST");
        assertThat(savedSession().getConversationId()).isNull();
    }

    @Test
    void lowConfidenceHandoffAcknowledgesRecordedTicketWithoutPromisingResponseTime() {
        TriageAssistant assistant = resultAssistant(result(List.of(), "ROUTINE", 0.4, false));
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());

        TriageResponse response = service.evaluate("轻微咳嗽，请帮我联系人工客服", "7", PATIENT_ID);

        assertThat(response.result().confidence()).isEqualTo(0.4);
        assertThat(response.handoffMessage()).isEqualTo(
            "已记录人工协助工单，但不保证会有人工回复，也不保证响应时间。");
        verify(handoffTickets).create(PATIENT_ID, "7", "LOW_CONFIDENCE_HUMAN_HELP");
    }

    @Test
    void modelEmergencyHandoffAcknowledgesRecordedTicketWithoutPromisingResponseTime() {
        TriageAssistant assistant = resultAssistant(result(List.of(), "EMERGENCY", 0.9, true));
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());

        TriageResponse response = service.evaluate("咳嗽两天，请帮我联系人工", "7", PATIENT_ID);

        assertThat(response.result().requiresEmergencyCare()).isTrue();
        assertThat(response.result().reasons()).containsExactly(
            "检测到可能危及生命的症状，请立即拨打 120 或前往急诊，不要继续自助挂号。");
        assertThat(response.handoffMessage()).isEqualTo(
            "已记录人工协助工单，但不保证会有人工回复，也不保证响应时间。");
        verify(handoffTickets).create(PATIENT_ID, "7", "EXPLICIT_STAFF_REQUEST");
    }

    @Test
    void ticketStorageFailureDoesNotClaimSuccessOrReplaceEmergencyResult() {
        when(handoffTickets.create(PATIENT_ID, "42", "EXPLICIT_STAFF_REQUEST"))
            .thenThrow(new IllegalStateException("ticket storage unavailable"));
        TriageService service = service(new EmergencyRuleEngine(), mock(TriageAssistant.class),
            new SensitiveDataSanitizer());

        TriageResponse response = service.evaluate("胸痛并且呼吸困难，请帮我联系人工", "42", PATIENT_ID);

        assertThat(response.result().requiresEmergencyCare()).isTrue();
        assertThat(response.result().reasons()).containsExactly(
            "检测到可能危及生命的症状，请立即拨打 120 或前往急诊，不要继续自助挂号。");
        assertThat(response.handoffMessage()).isEqualTo("暂时无法记录人工协助工单。");
    }

    @Test
    void triageWithoutHandoffHasNoHandoffAcknowledgment() {
        TriageAssistant assistant = resultAssistant(result(List.of(), "ROUTINE", 0.4, false));
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());

        TriageResponse response = service.evaluate("轻微咳嗽两天", null, PATIENT_ID);

        assertThat(response.result().confidence()).isEqualTo(0.4);
        assertThat(response.handoffMessage()).isNull();
        verifyNoInteractions(handoffTickets);
    }

    @Test
    void emergencyRulePreventsModelCall() {
        TriageAssistant assistant = mock(TriageAssistant.class);
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());

        TriageResult result = service.evaluate("我胸痛并且呼吸困难", null).result();

        assertThat(result.requiresEmergencyCare()).isTrue();
        assertThat(result.urgency()).isEqualTo("EMERGENCY");
        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.reasons()).anyMatch(reason -> reason.contains("120"));
        verifyNoInteractions(assistant, departments);
    }

    @Test
    void emergencyRunsBeforeSanitizerAndPersistsOnlyASafeSummary() {
        TriageAssistant assistant = mock(TriageAssistant.class);
        SensitiveDataSanitizer sanitizer = mock(SensitiveDataSanitizer.class);
        TriageService service = service(new EmergencyRuleEngine(), assistant, sanitizer);
        String rawSymptoms = "我胸痛并且呼吸困难，手机号是 " + PHONE;
        Instant before = Instant.now();

        TriageResult result = service.evaluate(rawSymptoms, "42", PATIENT_ID).result();

        assertThat(result.requiresEmergencyCare()).isTrue();
        verifyNoInteractions(assistant, sanitizer, departments);
        TriageSessionDocument saved = savedSession();
        assertThat(saved.getPatientId()).isEqualTo(PATIENT_ID);
        assertThat(saved.getConversationId()).isEqualTo("42");
        assertThat(saved.getSanitizedSummary()).doesNotContain(rawSymptoms, PHONE);
        assertThat(saved.getResult()).isEqualTo(result);
        assertThat(saved.getRuleVersion()).isEqualTo(EmergencyRuleEngine.VERSION);
        assertThat(saved.getModelName()).isEqualTo("not-called");
        assertThat(saved.getCreatedAt()).isBetween(before, Instant.now());
    }

    @Test
    void deterministicEmergencyRecordsDurableHoldBeforeBestEffortMongoWrite() {
        TriageService service = service(new EmergencyRuleEngine(), mock(TriageAssistant.class),
            new SensitiveDataSanitizer());

        service.evaluate("严重胸痛", null, PATIENT_ID);

        var order = inOrder(holds, sessions);
        order.verify(holds).recordEmergency(PATIENT_ID, "DETERMINISTIC_RULE");
        order.verify(sessions).save(any(TriageSessionDocument.class));
    }

    @Test
    void modelEmergencyRecordsDurableHoldBeforeBestEffortMongoWrite() {
        TriageAssistant assistant = resultAssistant(result(List.of(), "EMERGENCY", 0.9, true));
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());

        service.evaluate("咳嗽两天", null, PATIENT_ID);

        var order = inOrder(holds, sessions);
        order.verify(holds).recordEmergency(PATIENT_ID, "MODEL_FLAG");
        order.verify(sessions).save(any(TriageSessionDocument.class));
    }

    @Test
    void mongoOutageAndRecoveryCannotBypassDurableEmergencyHold() {
        EmergencyHoldRepository holdRepository = mock(EmergencyHoldRepository.class);
        AtomicReference<EmergencyHold> storedHold = new AtomicReference<>();
        when(holdRepository.save(any(EmergencyHold.class))).thenAnswer(invocation -> {
            EmergencyHold hold = invocation.getArgument(0);
            storedHold.set(hold);
            return hold;
        });
        when(holdRepository.findByPatientId(PATIENT_ID))
            .thenAnswer(invocation -> Optional.ofNullable(storedHold.get()));
        when(holdRepository.clearIfEarlier(eq(PATIENT_ID), any(), any()))
            .thenAnswer(invocation -> {
                storedHold.get().clear(Instant.now());
                return 1;
            });
        EmergencyHoldService durableHolds = new EmergencyHoldService(holdRepository);
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "ROUTINE", 0.9, false));
        stubDepartment(1L, "呼吸内科");
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer(),
            durableHolds);
        BookingSafetyService safety = new BookingSafetyService(durableHolds, sessions);
        when(sessions.save(any(TriageSessionDocument.class)))
            .thenThrow(new IllegalStateException("Mongo unavailable"));
        when(sessions.findByPatientIdOrderByCreatedAtDesc(PATIENT_ID)).thenReturn(List.of());

        assertThat(service.evaluate("严重胸痛", null, PATIENT_ID).result().requiresEmergencyCare()).isTrue();
        assertThat(safety.isEmergencyBlocked(PATIENT_ID)).isTrue();

        when(sessions.save(any(TriageSessionDocument.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        assertThat(service.evaluate("轻微咳嗽两天", null, PATIENT_ID).result().requiresEmergencyCare()).isFalse();

        assertThat(storedHold.get().getState()).isEqualTo(com.healbo.booking.EmergencyHoldState.CLEARED);
        assertThat(safety.isEmergencyBlocked(PATIENT_ID)).isFalse();
    }

    @Test
    void confidentSafeTriageWithoutStaffHelpClearsEarlierHold() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "ROUTINE", 0.55, false));
        stubDepartment(1L, "呼吸内科");
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());

        service.evaluate("轻微咳嗽两天", null, PATIENT_ID);

        verify(holds).clearAfterSafeTriage(org.mockito.ArgumentMatchers.eq(PATIENT_ID), any(Instant.class));
    }

    @Test
    void lowConfidenceTriageDoesNotClearHold() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "ROUTINE", 0.54, false));
        stubDepartment(1L, "呼吸内科");
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());

        service.evaluate("轻微咳嗽两天", null, PATIENT_ID);

        verify(holds, never()).clearAfterSafeTriage(any(), any());
    }

    @Test
    void staffHelpTriageDoesNotClearHoldEvenWithConfidentDepartment() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "ROUTINE", 0.9, false));
        stubDepartment(1L, "呼吸内科");
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());

        service.evaluate("轻微咳嗽，请帮我联系人工", null, PATIENT_ID);

        verify(holds, never()).clearAfterSafeTriage(any(), any());
    }

    @Test
    void repositoryFailureDoesNotSuppressDeterministicEmergencyResult() {
        TriageAssistant assistant = mock(TriageAssistant.class);
        when(sessions.save(any(TriageSessionDocument.class)))
            .thenThrow(new IllegalStateException("Mongo unavailable"));
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());

        TriageResult result = service.evaluate("无法叫醒病人", null).result();

        assertThat(result.requiresEmergencyCare()).isTrue();
        assertThat(result.urgency()).isEqualTo("EMERGENCY");
        assertThat(result.reasons()).containsExactly(
            "检测到可能危及生命的症状，请立即拨打 120 或前往急诊，不要继续自助挂号。");
        verifyNoInteractions(assistant, departments);
        verify(sessions).save(any(TriageSessionDocument.class));
    }

    @Test
    void persistenceFailureLogDoesNotLeakSymptomsIdentifiersOrCredentials(CapturedOutput output) {
        when(sessions.save(any(TriageSessionDocument.class)))
            .thenThrow(new IllegalStateException("storage failed for " + PHONE + " apiKey=offline-secret"));
        TriageService service = service(new EmergencyRuleEngine(), mock(TriageAssistant.class), new SensitiveDataSanitizer());

        TriageResult result = service.evaluate("我胸痛并且呼吸困难，手机是 " + PHONE, null, PATIENT_ID).result();

        assertThat(result.requiresEmergencyCare()).isTrue();
        assertThat(output).doesNotContain(PHONE, "offline-secret", "storage failed for");
    }

    @Test
    void repositoryFailureDoesNotSuppressModelEmergencyGuidanceEither() {
        when(sessions.save(any(TriageSessionDocument.class)))
            .thenThrow(new IllegalStateException("Mongo unavailable"));
        TriageResult raw = new TriageResult(List.of(), "EMERGENCY", List.of("立即服用阿司匹林"),
            List.of("去做心脏 CT"), 0.9, true);

        TriageResult result = service(new EmergencyRuleEngine(), resultAssistant(raw), new SensitiveDataSanitizer())
            .evaluate("咳嗽两天", null).result();

        assertThat(result.requiresEmergencyCare()).isTrue();
        assertThat(result.reasons()).containsExactly(
            "检测到可能危及生命的症状，请立即拨打 120 或前往急诊，不要继续自助挂号。");
        assertThat(result.missingInformation()).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("adversarialModelText")
    void ignoresAdversarialModelFreeTextInResponseAndPersistence(String unsafeText) {
        stubDepartment(1L, "呼吸内科");
        TriageResult raw = new TriageResult(List.of(1L), "ROUTINE", List.of(unsafeText),
            List.of(unsafeText), 0.8, false);

        TriageResult result = service(new EmergencyRuleEngine(), resultAssistant(raw), new SensitiveDataSanitizer())
            .evaluate("轻微咳嗽两天", null).result();

        assertThat(result.reasons()).containsExactly(
            "根据你描述的症状，建议优先考虑呼吸内科；本结果仅供参考。");
        assertThat(result.missingInformation()).isEmpty();
        assertThat(result.reasons().toString()).doesNotContain(unsafeText);
        assertThat(result.missingInformation().toString()).doesNotContain(unsafeText);
        assertThat(savedSession().getResult()).isEqualTo(result);
    }

    @Test
    void ignoresMyocardialInfarctionAspirinAndCtExample() {
        stubDepartment(1L, "呼吸内科");
        TriageResult raw = new TriageResult(List.of(1L), "URGENT", List.of(
            "你患有心肌梗死", "立即服用阿司匹林 300mg", "去做心脏 CT"),
            List.of(), 0.99, false);

        TriageResult result = service(new EmergencyRuleEngine(), resultAssistant(raw), new SensitiveDataSanitizer())
            .evaluate("胸口不舒服", null).result();

        assertThat(result.reasons()).containsExactly(
            "根据你描述的症状，建议优先考虑呼吸内科；本结果仅供参考。");
        assertThat(result.missingInformation()).isEmpty();
        assertThat(savedSession().getResult()).isEqualTo(result);
    }

    @Test
    void ignoresEvenBenignLookingModelTextAndPersistsOnlyFixedTemplates() {
        stubDepartment(1L, "呼吸内科");
        TriageResult raw = new TriageResult(List.of(1L), "ROUTINE",
            List.of("咳嗽持续两天，暂未出现呼吸困难"), List.of("请补充是否发热"), 0.8, false);

        TriageResult result = service(new EmergencyRuleEngine(), resultAssistant(raw), new SensitiveDataSanitizer())
            .evaluate("轻微咳嗽两天", null).result();

        assertThat(result.reasons()).containsExactly(
            "根据你描述的症状，建议优先考虑呼吸内科；本结果仅供参考。");
        assertThat(result.missingInformation()).isEmpty();
        assertThat(savedSession().getResult()).isEqualTo(result);
    }

    @Test
    void buildsReasonOnlyFromValidatedActiveDepartmentNames() {
        stubDepartment(1L, "呼吸内科");
        Department inactive = mock(Department.class);
        when(inactive.isActive()).thenReturn(false);
        when(departments.findById(2L)).thenReturn(Optional.of(inactive));
        when(departments.findById(999L)).thenReturn(Optional.empty());
        TriageResult raw = new TriageResult(List.of(999L, 1L, 2L), "ROUTINE",
            List.of("模型自由文本"), List.of("模型缺失信息"), 0.8, false);

        TriageResult result = service(new EmergencyRuleEngine(), resultAssistant(raw), new SensitiveDataSanitizer())
            .evaluate("轻微咳嗽两天", null).result();

        assertThat(result.departmentIds()).containsExactly(1L);
        assertThat(result.reasons()).containsExactly(
            "根据你描述的症状，建议优先考虑呼吸内科；本结果仅供参考。");
        assertThat(result.missingInformation()).containsExactly(
            "暂未找到合适的挂号科室，请补充信息并线下确认。");
        assertThat(savedSession().getResult()).isEqualTo(result);
    }

    @Test
    void rejectsUnknownDepartmentIds() {
        TriageAssistant assistant = resultAssistant(result(List.of(999L), "ROUTINE", 0.9, false));
        when(departments.findById(999L)).thenReturn(Optional.empty());

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("轻微咳嗽两天", null).result();

        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.reasons()).isEmpty();
        assertThat(result.missingInformation()).containsExactly(
            "暂未找到合适的挂号科室，请补充信息并线下确认。");
    }

    @Test
    void rejectsInactiveDepartments() {
        Department inactive = mock(Department.class);
        when(inactive.isActive()).thenReturn(false);
        when(departments.findById(2L)).thenReturn(Optional.of(inactive));
        TriageAssistant assistant = resultAssistant(result(List.of(2L), "ROUTINE", 0.9, false));

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("轻微咳嗽两天", null).result();

        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.reasons()).isEmpty();
        assertThat(result.missingInformation()).containsExactly(
            "暂未找到合适的挂号科室，请补充信息并线下确认。");
    }

    @Test
    void sanitizesBeforeModelAndListsOnlyActiveDepartments() {
        Department respiratory = department(1L, "呼吸内科");
        when(departments.findAllByActiveTrueOrderByNameAsc()).thenReturn(List.of(respiratory));
        when(departments.findById(1L)).thenReturn(Optional.of(respiratory));
        AtomicReference<String> modelSymptoms = new AtomicReference<>();
        AtomicReference<String> availableDepartments = new AtomicReference<>();
        TriageAssistant assistant = new TriageAssistant() {
            @Override
            public TriageResult evaluate(String symptoms, String available) {
                modelSymptoms.set(symptoms);
                availableDepartments.set(available);
                return result(List.of(1L), "ROUTINE", 0.82, false);
            }

            @Override
            public String modelName() {
                return "offline-triage-model";
            }
        };

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天，我的手机是 " + PHONE, "7", PATIENT_ID).result();

        assertThat(result.departmentIds()).containsExactly(1L);
        assertThat(modelSymptoms.get()).contains("咳嗽两天", "[手机号已隐藏]").doesNotContain(PHONE);
        assertThat(availableDepartments.get()).contains("1", "呼吸内科");
        assertThat(modelSymptoms.get()).contains("不做诊断", "处方", "个体化检查");
        TriageSessionDocument saved = savedSession();
        assertThat(saved.getSanitizedSummary()).contains("[手机号已隐藏]").doesNotContain(PHONE);
        assertThat(saved.getConversationId()).isEqualTo("7");
        assertThat(saved.getPatientId()).isEqualTo(PATIENT_ID);
        assertThat(saved.getResult()).isEqualTo(result);
        assertThat(saved.getRuleVersion()).isEqualTo(EmergencyRuleEngine.VERSION);
        assertThat(saved.getModelName()).isEqualTo("offline-triage-model");
    }

    @Test
    void lowConfidenceReturnsNoUniqueDepartmentAndConservativeGuidance() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "ROUTINE", 0.54, false));
        stubDepartment(1L, "呼吸内科");

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("轻微咳嗽两天", null).result();

        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.reasons()).isEmpty();
        assertThat(result.confidence()).isEqualTo(0.54);
        assertThat(result.missingInformation()).contains(
            "请补充症状持续时间、严重程度和伴随症状。");
    }

    @Test
    void confidenceAtThresholdKeepsValidDepartment() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "ROUTINE", 0.55, false));
        stubDepartment(1L, "呼吸内科");

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("轻微咳嗽两天", null).result();

        assertThat(result.departmentIds()).containsExactly(1L);
        assertThat(result.reasons()).containsExactly(
            "根据你描述的症状，建议优先考虑呼吸内科；本结果仅供参考。");
        assertThat(result.confidence()).isEqualTo(0.55);
    }

    @Test
    void clampsConfidenceAboveOne() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "URGENT", 1.8, false));
        stubDepartment(1L, "呼吸内科");

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天", null).result();

        assertThat(result.confidence()).isEqualTo(1.0);
    }

    @Test
    void clampsNonFiniteConfidenceConservatively() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "ROUTINE", Double.NaN, false));
        stubDepartment(1L, "呼吸内科");

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天", null).result();

        assertThat(result.confidence()).isZero();
        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.missingInformation()).isNotEmpty();
    }

    @Test
    void invalidUrgencyFallsBackToConservativeRoutineResult() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "CRITICAL", 0.9, false));
        stubDepartment(1L, "呼吸内科");

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天", null).result();

        assertThat(result.urgency()).isEqualTo("ROUTINE");
        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.reasons()).isEmpty();
        assertThat(result.missingInformation()).containsExactly(
            "暂时无法判断紧急程度，请尽快线下咨询医生。",
            "请补充症状持续时间、严重程度和伴随症状。");
    }

    @Test
    void modelEmergencyFlagUsesOnlyFixedGuidanceWithoutDepartment() {
        TriageResult raw = new TriageResult(List.of(1L), "EMERGENCY",
            List.of("你患有心肌梗死", "立即服用阿司匹林"), List.of("去做心脏 CT"), 0.9, true);
        TriageAssistant assistant = resultAssistant(raw);

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天", null).result();

        assertThat(result.requiresEmergencyCare()).isTrue();
        assertThat(result.urgency()).isEqualTo("EMERGENCY");
        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.reasons()).containsExactly(
            "检测到可能危及生命的症状，请立即拨打 120 或前往急诊，不要继续自助挂号。");
        assertThat(result.missingInformation()).isEmpty();
    }

    @Test
    void deduplicatesValidDepartmentIdsWithoutReorderingThem() {
        TriageAssistant assistant = resultAssistant(result(List.of(2L, 1L, 2L), "ROUTINE", 0.9, false));
        stubDepartment(2L, "内科");
        stubDepartment(1L, "呼吸内科");

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天", null).result();

        assertThat(result.departmentIds()).containsExactly(2L, 1L);
        assertThat(result.reasons()).containsExactly(
            "根据你描述的症状，建议优先考虑内科、呼吸内科；本结果仅供参考。");
    }

    @Test
    void nullModelResultProducesConservativeGuidanceInsteadOfFailing() {
        TriageAssistant assistant = (symptoms, available) -> null;

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天", null).result();

        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.confidence()).isZero();
        assertThat(result.missingInformation()).isNotEmpty();
    }

    @Test
    void lowConfidenceWithHumanHelpRequestCreatesHandoffTicket() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "ROUTINE", 0.4, false));
        stubDepartment(1L, "呼吸内科");

        service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("轻微咳嗽，请帮我联系人工客服", "7", PATIENT_ID);

        verify(handoffTickets).create(PATIENT_ID, "7", "LOW_CONFIDENCE_HUMAN_HELP");
    }

    @Test
    void explicitHumanHelpRequestCreatesTicketEvenWithConfidentTriage() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "ROUTINE", 0.9, false));
        stubDepartment(1L, "呼吸内科");

        service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("I need to speak with human staff", null, PATIENT_ID);

        verify(handoffTickets).create(PATIENT_ID, null, "EXPLICIT_STAFF_REQUEST");
    }

    @Test
    void ordinaryLowConfidenceTriageDoesNotCreateTicket() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "ROUTINE", 0.4, false));
        stubDepartment(1L, "呼吸内科");

        service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("轻微咳嗽两天", null, PATIENT_ID);

        verifyNoInteractions(handoffTickets);
    }

    @Test
    void logsOneRedactedTriageModelCallWithTraceAndModelMetadata() {
        MDC.put("traceId", "triage-trace");
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "ROUTINE", 0.9, false));
        stubDepartment(1L, "呼吸内科");

        service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天，我的手机是 " + PHONE, "7", PATIENT_ID).result();

        verify(modelLogger).log(eq(PATIENT_ID), eq("triage-trace"), eq("TRIAGE"),
            eq("offline-triage-model"), eq("healbo-triage-v1"), anyLong(), eq(true), eq(0), isNull());
    }

    @Test
    void logsTriageModelFailureWithoutRawSymptoms() {
        TriageAssistant assistant = mock(TriageAssistant.class);
        when(assistant.modelName()).thenReturn("offline-triage-model");
        when(assistant.evaluate(any(), any())).thenThrow(new IllegalStateException("provider failed for " + PHONE));

        assertThatThrownBy(() -> service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天，我的手机是 " + PHONE, null, PATIENT_ID))
            .isInstanceOf(ModelCallException.class);

        verify(modelLogger).log(eq(PATIENT_ID), any(), eq("TRIAGE"), eq("offline-triage-model"),
            eq("healbo-triage-v1"), anyLong(), eq(false), eq(0), isNull());
        verifyNoInteractions(handoffTickets);
    }

    @Test
    void ambiguousNameIntroductionRequiresResubmissionBeforeModelOrPersistence() {
        TriageAssistant assistant = mock(TriageAssistant.class);
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());

        assertThatThrownBy(() -> service.evaluate("我叫张三皮肤痒", null, PATIENT_ID))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(exception -> {
                ResponseStatusException status = (ResponseStatusException) exception;
                assertThat(status.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                assertThat(status.getReason()).isEqualTo("请去掉姓名后重新提交症状");
            });

        verifyNoInteractions(assistant, departments, sessions, handoffTickets);
    }

    @Test
    void blankSymptomsAreRejectedBeforeAnyModelOrPersistenceWork() {
        TriageAssistant assistant = mock(TriageAssistant.class);
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());

        assertThatThrownBy(() -> service.evaluate("   ", null))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(exception -> assertThat(((ResponseStatusException) exception).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST));
        verifyNoInteractions(assistant, departments, sessions);
    }

    private static Stream<String> adversarialModelText() {
        return Stream.of(
            "你患有心肌梗死",
            "可能是心肌梗死",
            "心肌梗死诊断成立",
            "这是中风引起的",
            "建议服用阿司匹林 300mg",
            "每日口服布洛芬 2 次",
            "please take aspirin 300 mg",
            "use one tablet of paracetamol",
            "去做心脏 CT",
            "建议安排冠状动脉造影",
            "需要检查心电图",
            "please get a chest CT scan",
            "you need an MRI scan",
            "立即接受手术治疗",
            "建议进行支架手术",
            "start antibiotic treatment",
            "you should have surgery",
            "consider a CT scan",
            "book an MRI appointment",
            "arrange a coronary angiogram",
            "去拍个胸片",
            "照个 X 光",
            "吃点药",
            "开一副处方",
            "马上手术",
            "start physiotherapy",
            "your condition is consistent with myocardial infarction",
            "你可能得了感冒",
            "you probably have the flu",
            "建议多休息并多喝水",
            "ＡＳＰＩＲＩＮ ３００ ｍｇ",
            "立即服用阿 司 匹 林 ３００ ｍｇ",
            "take a.s.p.i.r.i.n 300 mg",
            "please arrange a chest CT scan",
            "请做心肺复苏",
            "避免自行服药"
        );
    }

    private TriageService service(
            EmergencyRuleEngine rules,
            TriageAssistant assistant,
            SensitiveDataSanitizer sanitizer
    ) {
        when(conversations.findById(anyString())).thenAnswer(invocation ->
            Optional.of(conversation(PATIENT_ID)));
        return service(rules, assistant, sanitizer, holds);
    }

    private TriageService service(
            EmergencyRuleEngine rules,
            TriageAssistant assistant,
            SensitiveDataSanitizer sanitizer,
            EmergencyHoldService emergencyHolds
    ) {
        when(conversations.findById(anyString())).thenAnswer(invocation ->
            Optional.of(conversation(PATIENT_ID)));
        return new TriageService(rules, assistant, departments, conversations, sessions, sanitizer,
            modelLogger, handoffTickets, emergencyHolds);
    }

    private static ConversationDocument conversation(String patientId) {
        ConversationDocument conversation = mock(ConversationDocument.class);
        when(conversation.getPatientId()).thenReturn(patientId);
        return conversation;
    }

    private TriageSessionDocument savedSession() {
        ArgumentCaptor<TriageSessionDocument> captor = ArgumentCaptor.forClass(TriageSessionDocument.class);
        verify(sessions).save(captor.capture());
        return captor.getValue();
    }

    private void stubDepartment(Long id, String name) {
        Department department = department(id, name);
        when(departments.findById(id)).thenReturn(Optional.of(department));
    }

    private static Department department(Long id, String name) {
        Department department = mock(Department.class);
        when(department.getId()).thenReturn(id);
        when(department.getName()).thenReturn(name);
        when(department.isActive()).thenReturn(true);
        return department;
    }

    private static TriageResult result(
            List<Long> departmentIds,
            String urgency,
            double confidence,
            boolean requiresEmergencyCare
    ) {
        return new TriageResult(departmentIds, urgency, List.of("模型建议"), List.of(), confidence,
            requiresEmergencyCare);
    }

    private static TriageAssistant resultAssistant(TriageResult result) {
        return new TriageAssistant() {
            @Override
            public TriageResult evaluate(String symptoms, String availableDepartments) {
                return result;
            }

            @Override
            public String modelName() {
                return "offline-triage-model";
            }
        };
    }
}
