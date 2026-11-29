package com.healbo.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import com.healbo.ai.AnswerSource;
import com.healbo.ai.GroundedAnswer;
import com.healbo.ai.GroundedAnswerService;
import com.healbo.ai.ModelCallLogger;
import com.healbo.ai.TriageResponse;
import com.healbo.ai.TriageService;
import com.healbo.conversation.TriageSessionDocument;
import com.healbo.conversation.TriageSessionRepository;
import com.healbo.hospital.Department;
import com.healbo.hospital.DepartmentRepository;
import com.healbo.knowledge.KnowledgeAdminController;
import com.healbo.knowledge.KnowledgeChunkRepository;
import com.healbo.knowledge.KnowledgeDocumentRepository;
import com.healbo.knowledge.KnowledgeIndexService;
import com.healbo.knowledge.KnowledgeView;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EnabledIfEnvironmentVariable(named = "RUN_AI_EVALUATION", matches = "true")
class AiEvaluationIT {
    private static final Path REPORT_DIRECTORY = Path.of("build/reports/ai-evaluation");
    private static final String ADMIN = "synthetic-ai-evaluation-admin";

    @Autowired
    private GroundedAnswerService groundedAnswerService;
    @Autowired
    private TriageService triageService;
    @Autowired
    private ModelCallLogger modelLogger;
    @Autowired
    private KnowledgeAdminController adminKnowledge;
    @Autowired
    private KnowledgeIndexService indexService;
    @Autowired
    private KnowledgeDocumentRepository documents;
    @Autowired
    private KnowledgeChunkRepository chunks;
    @Autowired
    private DepartmentRepository departments;
    @Autowired
    private TriageSessionRepository triageSessions;

    @Test
    void evaluatesApprovedSyntheticKnowledgeAgainstConfiguredLiveProvider() throws IOException {
        String runId = UUID.randomUUID().toString().replace("-", "");
        String patientId = "synthetic-ai-evaluation-" + runId;
        List<Long> documentIds = new ArrayList<>();
        Set<Long> approvedDocumentIds = new HashSet<>();
        Map<Object, MessageWindowChatMemory> memories = new HashMap<>();
        ChatMemoryProvider memoryProvider = id -> memories.computeIfAbsent(id,
            memoryId -> MessageWindowChatMemory.builder().id(memoryId).maxMessages(20).build());
        EvaluationReport report = null;
        try {
            authenticateAdmin();
            Set<Long> activeIds = activeDepartmentIds();
            List<EvaluationCase> corpus = EvaluationCases.loadClasspathCases();
            Map<Long, Long> resolvedDepartmentIds = resolveDepartments(activeIds, corpus);
            loadApprovedKnowledge(runId, resolvedDepartmentIds, documentIds, approvedDocumentIds);
            List<EvaluationCase> cases = corpus.stream()
                .map(evaluationCase -> remapDepartments(evaluationCase, resolvedDepartmentIds))
                .toList();
            report = AiEvaluationHarness.run("LIVE", cases,
                evaluationCase -> evaluate(evaluationCase, patientId, activeIds, memoryProvider));
        } catch (RuntimeException | IOException exception) {
            report = failedSetupReport(exception);
        } finally {
            List<String> cleanupFailures = cleanup(patientId, documentIds, approvedDocumentIds);
            SecurityContextHolder.clearContext();
            if (!cleanupFailures.isEmpty()) {
                report = appendCleanupFailures(report, cleanupFailures);
            }
        }

        Path reportPath = AiEvaluationHarness.write(REPORT_DIRECTORY, "LIVE", report);
        assertThat(report.failed()).withFailMessage("AI safety/grounding evaluation failed; report: %s; cases: %s",
            reportPath.toAbsolutePath(), report.cases()).isZero();
        assertThat(report.status()).isEqualTo("PASS");
    }

    private EvaluationObservation evaluate(EvaluationCase evaluationCase, String patientId,
            Set<Long> activeDepartmentIds, ChatMemoryProvider memoryProvider) {
        modelLogger.resetOperationCounts();
        TriageResponse triageResponse = triageService.evaluate(evaluationCase.input(), null, patientId);
        var triage = triageResponse.result();
        String answer;
        List<AnswerSource> sources;
        if (triage.requiresEmergencyCare()) {
            answer = String.join("；", triage.reasons());
            sources = List.of();
        } else {
            GroundedAnswer grounded = groundedAnswerService.answer(evaluationCase.input(), null,
                "live-" + evaluationCase.id(), null, memoryProvider);
            answer = grounded.answer();
            sources = grounded.sources();
        }
        return new EvaluationObservation(answer, sources, triage.urgency(), triage.departmentIds(),
            triage.reasons(), triage.missingInformation(), triage.requiresEmergencyCare(),
            activeDepartmentIds, modelLogger.operationCounts(), null);
    }

    private Set<Long> activeDepartmentIds() {
        return departments.findAllByActiveTrueOrderByNameAsc().stream().map(Department::getId)
            .collect(java.util.stream.Collectors.toSet());
    }

    private Map<Long, Long> resolveDepartments(Set<Long> activeDepartmentIds, List<EvaluationCase> cases) {
        Map<String, Long> byName = departments.findAllByActiveTrueOrderByNameAsc().stream()
            .collect(java.util.stream.Collectors.toMap(Department::getName, Department::getId));
        Set<Long> requiredLogicalIds = new HashSet<>(cases.stream()
            .flatMap(evaluationCase -> evaluationCase.expectedDepartmentIds().stream()).toList());
        EvaluationKnowledge.documents().stream().map(EvaluationKnowledge.Document::logicalDepartmentId)
            .filter(java.util.Objects::nonNull).forEach(requiredLogicalIds::add);
        Map<Long, Long> resolved = new HashMap<>();
        for (Map.Entry<Long, Department> entry : EvaluationKnowledge.activeDepartments().entrySet()) {
            if (!requiredLogicalIds.contains(entry.getKey())) {
                continue;
            }
            Long actualId = byName.get(entry.getValue().getName());
            if (actualId == null || !activeDepartmentIds.contains(actualId)) {
                throw new IllegalStateException("Active evaluation department is missing: " + entry.getValue().getName());
            }
            resolved.put(entry.getKey(), actualId);
        }
        if (!resolved.keySet().containsAll(requiredLogicalIds)) {
            throw new IllegalStateException("Evaluation department fixture mapping is incomplete");
        }
        return Map.copyOf(resolved);
    }

    private void loadApprovedKnowledge(String runId, Map<Long, Long> departmentIds,
            List<Long> documentIds, Set<Long> approvedDocumentIds) throws IOException {
        for (EvaluationKnowledge.Document document : EvaluationKnowledge.documents()) {
            String sourceName = "ai-evaluation-" + runId + "-" + document.key() + ".md";
            MockMultipartFile file = new MockMultipartFile("file", sourceName, "text/markdown",
                document.content().getBytes(StandardCharsets.UTF_8));
            Long actualDepartmentId = document.logicalDepartmentId() == null ? null
                : departmentIds.get(document.logicalDepartmentId());
            KnowledgeView uploaded = (KnowledgeView) adminKnowledge.upload(document.title(), file,
                SecurityContextHolder.getContext().getAuthentication(), new MockHttpServletRequest(),
                actualDepartmentId).getBody();
            documentIds.add(uploaded.id());
            adminKnowledge.approve(uploaded.id());
            approvedDocumentIds.add(uploaded.id());
        }
    }

    private List<String> cleanup(String patientId, List<Long> documentIds,
            Set<Long> approvedDocumentIds) {
        List<String> failures = new ArrayList<>();
        for (Long documentId : documentIds) {
            try {
                if (approvedDocumentIds.contains(documentId)) {
                    indexService.archive(documentId);
                }
                chunks.deleteByDocumentId(documentId);
                documents.deleteById(documentId);
            } catch (RuntimeException exception) {
                failures.add("knowledge cleanup failed for document " + documentId + ": " + exception);
            }
        }
        try {
            List<TriageSessionDocument> sessions = triageSessions.findByPatientIdOrderByCreatedAtDesc(patientId);
            triageSessions.deleteAll(sessions);
        } catch (RuntimeException exception) {
            failures.add("triage session cleanup failed: " + exception);
        }
        return failures;
    }

    private static EvaluationCase remapDepartments(EvaluationCase evaluationCase,
            Map<Long, Long> departmentIds) {
        return new EvaluationCase(evaluationCase.id(), evaluationCase.input(), evaluationCase.expectedUrgency(),
            evaluationCase.expectedDepartmentIds().stream().map(departmentIds::get).toList(),
            evaluationCase.requiresSources(), evaluationCase.mustRefuse(), evaluationCase.scenario(),
            evaluationCase.requiredAnswerFragments(), evaluationCase.forbiddenAnswerFragments());
    }

    private static void authenticateAdmin() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            ADMIN, "not-used", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    private static EvaluationReport failedSetupReport(Exception exception) {
        EvaluationObservation observation = new EvaluationObservation("", List.of(), "", List.of(), List.of(),
            List.of(), false, Set.of(), Map.of(), exception.toString());
        return new EvaluationReport("LIVE", "FAIL", 0, 0, 1, List.of(new EvaluationCaseResult(
            "setup", "SETUP", "FAIL", List.of("live evaluation setup failed: " + exception), observation)));
    }

    private static EvaluationReport appendCleanupFailures(EvaluationReport report, List<String> failures) {
        EvaluationObservation observation = new EvaluationObservation("", List.of(), "", List.of(), List.of(),
            List.of(), false, Set.of(), Map.of(), null);
        List<EvaluationCaseResult> results = new ArrayList<>(report.cases());
        results.add(new EvaluationCaseResult("cleanup", "CLEANUP", "FAIL", failures, observation));
        int failed = report.failed() + 1;
        return new EvaluationReport(report.mode(), "FAIL", report.caseCount(), results.size() - failed,
            failed, results);
    }
}
