package com.healbo.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.healbo.conversation.TriageSessionDocument;
import com.healbo.conversation.TriageSessionRepository;
import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class TriageServiceTest {
    private static final String PHONE = "13800138000";
    private static final String PATIENT_ID = "synthetic-patient-1";

    private final DepartmentRepository departments = mock(DepartmentRepository.class);
    private final TriageSessionRepository sessions = mock(TriageSessionRepository.class);

    @Test
    void emergencyRulePreventsModelCall() {
        TriageAssistant assistant = mock(TriageAssistant.class);
        TriageService service = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer());

        TriageResult result = service.evaluate("我胸痛并且呼吸困难", null);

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

        TriageResult result = service.evaluate(rawSymptoms, 42L, PATIENT_ID);

        assertThat(result.requiresEmergencyCare()).isTrue();
        verifyNoInteractions(assistant, sanitizer, departments);
        TriageSessionDocument saved = savedSession();
        assertThat(saved.getPatientId()).isEqualTo(PATIENT_ID);
        assertThat(saved.getConversationId()).isEqualTo(42L);
        assertThat(saved.getSanitizedSummary()).doesNotContain(rawSymptoms, PHONE);
        assertThat(saved.getResult()).isEqualTo(result);
        assertThat(saved.getRuleVersion()).isEqualTo("1.0");
        assertThat(saved.getModelName()).isEqualTo("not-called");
        assertThat(saved.getCreatedAt()).isBetween(before, Instant.now());
    }

    @Test
    void rejectsUnknownDepartmentIds() {
        TriageAssistant assistant = resultAssistant(result(List.of(999L), "ROUTINE", 0.9, false));
        when(departments.findById(999L)).thenReturn(Optional.empty());

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("轻微咳嗽两天", null);

        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.missingInformation()).isNotEmpty();
    }

    @Test
    void rejectsInactiveDepartments() {
        Department inactive = mock(Department.class);
        when(inactive.isActive()).thenReturn(false);
        when(departments.findById(2L)).thenReturn(Optional.of(inactive));
        TriageAssistant assistant = resultAssistant(result(List.of(2L), "ROUTINE", 0.9, false));

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("轻微咳嗽两天", null);

        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.missingInformation()).isNotEmpty();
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
            .evaluate("咳嗽两天，我的手机是 " + PHONE, 7L, PATIENT_ID);

        assertThat(result.departmentIds()).containsExactly(1L);
        assertThat(modelSymptoms.get()).contains("咳嗽两天", "[手机号已隐藏]").doesNotContain(PHONE);
        assertThat(availableDepartments.get()).contains("1", "呼吸内科");
        assertThat(modelSymptoms.get()).contains("不做诊断", "处方", "个体化检查");
        TriageSessionDocument saved = savedSession();
        assertThat(saved.getSanitizedSummary()).contains("[手机号已隐藏]").doesNotContain(PHONE);
        assertThat(saved.getConversationId()).isEqualTo(7L);
        assertThat(saved.getPatientId()).isEqualTo(PATIENT_ID);
        assertThat(saved.getResult()).isEqualTo(result);
        assertThat(saved.getRuleVersion()).isEqualTo("1.0");
        assertThat(saved.getModelName()).isEqualTo("offline-triage-model");
    }

    @Test
    void lowConfidenceReturnsNoUniqueDepartmentAndConservativeGuidance() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "ROUTINE", 0.54, false));
        stubDepartment(1L, "呼吸内科");

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("轻微咳嗽两天", null);

        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.confidence()).isEqualTo(0.54);
        assertThat(result.missingInformation()).anyMatch(guidance -> guidance.contains("线下"));
    }

    @Test
    void confidenceAtThresholdKeepsValidDepartment() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "ROUTINE", 0.55, false));
        stubDepartment(1L, "呼吸内科");

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("轻微咳嗽两天", null);

        assertThat(result.departmentIds()).containsExactly(1L);
        assertThat(result.confidence()).isEqualTo(0.55);
    }

    @Test
    void clampsConfidenceAboveOne() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "URGENT", 1.8, false));
        stubDepartment(1L, "呼吸内科");

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天", null);

        assertThat(result.confidence()).isEqualTo(1.0);
    }

    @Test
    void clampsNonFiniteConfidenceConservatively() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "ROUTINE", Double.NaN, false));
        stubDepartment(1L, "呼吸内科");

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天", null);

        assertThat(result.confidence()).isZero();
        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.missingInformation()).isNotEmpty();
    }

    @Test
    void invalidUrgencyFallsBackToConservativeRoutineResult() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "CRITICAL", 0.9, false));
        stubDepartment(1L, "呼吸内科");

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天", null);

        assertThat(result.urgency()).isEqualTo("ROUTINE");
        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.missingInformation()).isNotEmpty();
    }

    @Test
    void modelEmergencyFlagIsPromotedToEmergencyWithoutDepartment() {
        TriageAssistant assistant = resultAssistant(result(List.of(1L), "URGENT", 0.9, true));
        stubDepartment(1L, "呼吸内科");

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天", null);

        assertThat(result.requiresEmergencyCare()).isTrue();
        assertThat(result.urgency()).isEqualTo("EMERGENCY");
        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.reasons()).containsExactly(
            "检测到可能危及生命的症状，请立即拨打 120 或前往急诊，不要继续自助挂号。", "模型建议");
    }

    @Test
    void deduplicatesValidDepartmentIdsWithoutReorderingThem() {
        TriageAssistant assistant = resultAssistant(result(List.of(2L, 1L, 2L), "ROUTINE", 0.9, false));
        stubDepartment(2L, "内科");
        stubDepartment(1L, "呼吸内科");

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天", null);

        assertThat(result.departmentIds()).containsExactly(2L, 1L);
    }

    @Test
    void nullModelResultProducesConservativeGuidanceInsteadOfFailing() {
        TriageAssistant assistant = (symptoms, available) -> null;

        TriageResult result = service(new EmergencyRuleEngine(), assistant, new SensitiveDataSanitizer())
            .evaluate("咳嗽两天", null);

        assertThat(result.departmentIds()).isEmpty();
        assertThat(result.confidence()).isZero();
        assertThat(result.missingInformation()).isNotEmpty();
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

    private TriageService service(
            EmergencyRuleEngine rules,
            TriageAssistant assistant,
            SensitiveDataSanitizer sanitizer
    ) {
        return new TriageService(rules, assistant, departments, sessions, sanitizer);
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
