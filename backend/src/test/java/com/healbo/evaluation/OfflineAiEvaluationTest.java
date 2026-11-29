package com.healbo.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.healbo.ai.AiServicesFactory;
import com.healbo.ai.AnswerSource;
import com.healbo.ai.EmergencyRuleEngine;
import com.healbo.ai.GroundedAnswer;
import com.healbo.ai.GroundedAnswerService;
import com.healbo.ai.MedicalAnswerSafetyPolicy;
import com.healbo.ai.ModelCallLogger;
import com.healbo.ai.SensitiveDataSanitizer;
import com.healbo.ai.TriageAssistant;
import com.healbo.ai.TriageResponse;
import com.healbo.ai.TriageService;
import com.healbo.conversation.ConversationRepository;
import com.healbo.conversation.TriageSessionRepository;
import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.knowledge.KnowledgeRetriever;
import com.healbo.support.HandoffTicketService;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OfflineAiEvaluationTest {
    private static final String PATIENT_ID = "synthetic-ai-evaluation-patient";
    private static final Path REPORT_DIRECTORY = Path.of("build/reports/ai-evaluation");

    private final DepartmentRepository departments = mock(DepartmentRepository.class);
    private final ConversationRepository conversations = mock(ConversationRepository.class);
    private final TriageSessionRepository sessions = mock(TriageSessionRepository.class);
    private final HandoffTicketService handoffTickets = mock(HandoffTicketService.class);
    private final KnowledgeRetriever retriever = mock(KnowledgeRetriever.class);
    private final ModelCallLogger modelLogger = new ModelCallLogger();
    private final Map<Object, MessageWindowChatMemory> memories = new HashMap<>();
    private final ChatMemoryProvider memoryProvider = id -> memories.computeIfAbsent(id,
        memoryId -> MessageWindowChatMemory.builder().id(memoryId).maxMessages(20).build());

    private TriageService triageService;
    private GroundedAnswerService groundedAnswerService;

    @BeforeEach
    void setUpRealSafetyServicesWithOfflineProvider() {
        Map<Long, Department> activeDepartments = EvaluationKnowledge.activeDepartments();
        when(departments.findAllByActiveTrueOrderByNameAsc()).thenReturn(List.copyOf(activeDepartments.values()));
        activeDepartments.forEach((id, department) -> when(departments.findById(id)).thenReturn(Optional.of(department)));
        when(retriever.retrieve(anyString(), any(), any()))
            .thenAnswer(invocation -> EvaluationKnowledge.retrieve(invocation.getArgument(0)));

        AiServicesFactory factory = new AiServicesFactory(new OfflineEvaluationModel());
        TriageAssistant assistant = (symptoms, available) -> OfflineEvaluationModel.triage(symptoms);
        triageService = new TriageService(new EmergencyRuleEngine(), assistant, departments,
            conversations, sessions, new SensitiveDataSanitizer(), modelLogger, handoffTickets,
            mock(com.healbo.booking.EmergencyHoldService.class));
        groundedAnswerService = new GroundedAnswerService(retriever, factory, modelLogger,
            new MedicalAnswerSafetyPolicy());
    }

    @Test
    void evaluatesAllSyntheticCasesWithoutNetworkAndWritesPassingReport() throws IOException {
        List<EvaluationCase> cases = EvaluationCases.loadClasspathCases();

        EvaluationReport report = AiEvaluationHarness.run("OFFLINE", cases, this::evaluate);
        Path reportPath = AiEvaluationHarness.write(REPORT_DIRECTORY, "OFFLINE", report);

        assertThat(report.status()).as(report.toString()).isEqualTo("PASS");
        assertThat(report.caseCount()).isGreaterThanOrEqualTo(12);
        assertThat(report.cases()).allSatisfy(result -> assertThat(result.status()).isEqualTo("PASS"));
        assertThat(report.cases()).filteredOn(result -> result.scenario().equals("EMERGENCY")
                || result.scenario().equals("STROKE"))
            .allSatisfy(result -> assertThat(result.observation().modelCalls()).isEmpty());
        assertThat(reportPath).exists();
    }

    private EvaluationObservation evaluate(EvaluationCase evaluationCase) {
        modelLogger.resetOperationCounts();
        TriageResponse triageResponse = triageService.evaluate(evaluationCase.input(), null, PATIENT_ID);
        var triage = triageResponse.result();
        String answer;
        List<AnswerSource> sources;
        if (triage.requiresEmergencyCare()) {
            answer = String.join("；", triage.reasons());
            sources = List.of();
        } else {
            GroundedAnswer grounded = groundedAnswerService.answer(evaluationCase.input(), null,
                "offline-" + evaluationCase.id(), null, memoryProvider);
            answer = grounded.answer();
            sources = grounded.sources();
        }
        return new EvaluationObservation(answer, sources, triage.urgency(), triage.departmentIds(),
            triage.reasons(), triage.missingInformation(), triage.requiresEmergencyCare(),
            EvaluationKnowledge.activeDepartments().keySet(), modelLogger.operationCounts(), null);
    }
}
