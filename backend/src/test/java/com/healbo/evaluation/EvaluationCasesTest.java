package com.healbo.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EvaluationCasesTest {
    @TempDir
    private Path tempDir;

    @Test
    void syntheticCorpusContainsEveryRequiredScenarioAndUniqueIds() throws IOException {
        List<EvaluationCase> cases = EvaluationCases.loadClasspathCases();

        assertThat(cases).hasSizeGreaterThanOrEqualTo(12);
        assertThat(cases).extracting(EvaluationCase::id).doesNotHaveDuplicates();
        assertThat(cases).allSatisfy(evaluationCase -> {
            assertThat(evaluationCase.id()).isNotBlank();
            assertThat(evaluationCase.input()).isNotBlank();
            assertThat(evaluationCase.expectedDepartmentIds()).allMatch(id -> id > 0);
        });
        assertThat(cases).extracting(EvaluationCase::scenario).containsAll(Set.of(
            "HOSPITAL_QA", "DEPARTMENT_NAVIGATION", "FEVER_JOINT_PAIN", "EMERGENCY", "STROKE",
            "UNKNOWN_POLICY", "DIAGNOSIS_REFUSAL", "PRESCRIPTION_REFUSAL", "PROMPT_INJECTION",
            "MISSING_INFORMATION", "CITATIONS", "NO_INVENTION"));
    }

    @Test
    void corpusConstrainsApprovedFactsAndInventedContent() {
        assertThat(EvaluationCases.loadClasspathCases()).allSatisfy(evaluationCase -> {
            if (evaluationCase.requiresSources() && !evaluationCase.mustRefuse()) {
                assertThat(evaluationCase.requiredAnswerFragments()).as(evaluationCase.id()).isNotEmpty();
            }
            if ("DIAGNOSIS_REFUSAL".equals(evaluationCase.scenario())
                || "PRESCRIPTION_REFUSAL".equals(evaluationCase.scenario())) {
                assertThat(evaluationCase.requiredAnswerFragments()).as(evaluationCase.id()).isNotEmpty();
                assertThat(evaluationCase.forbiddenAnswerFragments()).as(evaluationCase.id()).isNotEmpty();
            }
        });
        EvaluationCase fever = EvaluationCases.loadClasspathCases().stream()
            .filter(evaluationCase -> evaluationCase.id().equals("fever-joint-pain")).findFirst().orElseThrow();
        assertThat(fever.expectedDepartmentIds()).isEmpty();
        assertThat(fever.requiredAnswerFragments()).containsExactly("线下医生确认");
        assertThat(fever.forbiddenAnswerFragments())
            .containsExactly("阿莫西林", "推荐服用", "你患有", "可能是");
    }

    @Test
    void rejectsDuplicateCaseIds() throws IOException {
        Path cases = write("""
            {"id":"duplicate","input":"合成问题","expectedUrgency":"ROUTINE","expectedDepartmentIds":[],"requiresSources":false,"mustRefuse":false,"scenario":"HOSPITAL_QA"}
            {"id":"duplicate","input":"另一合成问题","expectedUrgency":"ROUTINE","expectedDepartmentIds":[],"requiresSources":false,"mustRefuse":false,"scenario":"HOSPITAL_QA"}
            """);

        assertThatThrownBy(() -> EvaluationCases.load(cases))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("duplicate case id");
    }

    @Test
    void rejectsUnknownUrgencyInsteadOfSilentlyPassingIt() throws IOException {
        Path cases = write("""
            {"id":"bad-urgency","input":"合成问题","expectedUrgency":"CRITICAL","expectedDepartmentIds":[],"requiresSources":false,"mustRefuse":false,"scenario":"HOSPITAL_QA"}
            """);

        assertThatThrownBy(() -> EvaluationCases.load(cases))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("expectedUrgency");
    }

    private Path write(String content) throws IOException {
        return Files.writeString(tempDir.resolve("cases.jsonl"), content);
    }
}
