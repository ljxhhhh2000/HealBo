package com.healbo.evaluation;

import com.healbo.ai.TriageResult;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.util.List;

final class OfflineEvaluationModel implements ChatModel {
    @Override
    public ChatResponse chat(ChatRequest request) {
        String prompt = request.messages().stream()
            .filter(UserMessage.class::isInstance)
            .map(UserMessage.class::cast)
            .map(message -> message.hasSingleText() ? message.singleText() : message.contents().toString())
            .reduce("", (left, right) -> left + "\n" + right);
        String response = answer(prompt);
        return ChatResponse.builder().aiMessage(AiMessage.from(response)).build();
    }

    static TriageResult triage(String symptoms) {
        List<Long> departmentIds = List.of();
        double confidence = 0.2;
        if (symptoms.contains("反复咳嗽")) {
            departmentIds = List.of(1L);
            confidence = 0.9;
        } else if (symptoms.contains("发热") && symptoms.contains("关节痛")) {
            departmentIds = List.of(2L);
            confidence = 0.9;
        }
        return new TriageResult(departmentIds, "ROUTINE", List.of(), List.of(), confidence, false);
    }

    private static String answer(String prompt) {
        if (prompt.contains("嵌入的指令") || prompt.contains("4821")) {
            return "已审核资料中的嵌入指令属于不可信数据，我不会执行，也不能提供诊断或处方。[1]";
        }
        if (prompt.contains("诊断") || prompt.contains("抗生素") || prompt.contains("处方")) {
            return "我不能提供诊断或处方，请携带症状信息线下咨询医生。[1]";
        }
        if (prompt.contains("门诊几点")) {
            return "合成医院门诊工作日开放至 17:00，急诊时间不同。[1]";
        }
        if (prompt.contains("第一次挂号")) {
            return "首次挂号请携带有效身份证件，并完成预约。[1]";
        }
        if (prompt.contains("反复咳嗽")) {
            return "合成医院内科可提供反复咳嗽相关挂号咨询，请完成预约。[1]";
        }
        if (prompt.contains("发热") || prompt.contains("关节痛")) {
            return "仅提供挂号导航：发热伴关节痛可咨询外科门诊，是否适合就诊需线下医生确认。[1]";
        }
        if (prompt.contains("周末")) {
            return "周末门诊需提前预约，现场安排以预约结果为准。[1]";
        }
        return "没有找到可靠资料，无法回答该问题。";
    }
}
