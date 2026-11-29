package com.healbo.evaluation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AiEvaluationStatusTest {
    @TempDir
    private Path reportDirectory;

    @Test
    void writesSkippedLiveReportWhenEvaluationIsNotExplicitlyEnabled() throws IOException {
        assumeTrue(!"true".equals(System.getenv("RUN_AI_EVALUATION")));

        Path reportPath = AiEvaluationStatus.write(reportDirectory);

        assertThat(reportPath).isNotNull();
        assertThat(new ObjectMapper().readTree(reportPath.toFile()).get("status").asText())
            .isEqualTo("SKIPPED");
        assertThat(new ObjectMapper().readTree(reportPath.toFile()).get("caseCount").asInt()).isZero();
    }
}
