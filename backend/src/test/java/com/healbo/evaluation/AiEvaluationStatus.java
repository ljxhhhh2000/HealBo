package com.healbo.evaluation;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

final class AiEvaluationStatus {
    private AiEvaluationStatus() {
    }

    static boolean enabled() {
        return "true".equals(System.getenv("RUN_AI_EVALUATION"));
    }

    static Path write(Path reportDirectory) throws IOException {
        if (enabled()) {
            return null;
        }
        return AiEvaluationHarness.write(reportDirectory, "LIVE",
            new EvaluationReport("LIVE", "SKIPPED", 0, 0, 0, List.of()));
    }
}
