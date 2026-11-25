package com.healbo.conversation;

import com.healbo.ai.AnswerSource;
import java.util.List;

public record ChatResponse(
    String conversationId,
    String answer,
    List<AnswerSource> sources,
    String traceId
) {}
