package com.healbo.conversation;

import com.healbo.ai.AnswerSource;
import com.healbo.ai.TriageResponse;
import java.util.List;

public record ChatResponse(
    String conversationId,
    String answer,
    List<AnswerSource> sources,
    String traceId,
    TriageResponse triage,
    List<MessageDocument> exchange
) {}
