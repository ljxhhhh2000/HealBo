package com.healbo.ai;

import java.util.List;

public record GroundedAnswer(
    String answer,
    List<AnswerSource> sources,
    String traceId
) {
    public record AnswerSource(String title, int version, String chunkId) {}
}
