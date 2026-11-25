package com.healbo.ai;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class EmergencyRuleEngine {
    public static final String VERSION = "1.0";
    private static final String EMERGENCY_MESSAGE =
        "检测到可能危及生命的症状，请立即拨打 120 或前往急诊，不要继续自助挂号。";
    private static final EmergencyRule EMERGENCY = new EmergencyRule(true, EMERGENCY_MESSAGE);

    private static final List<Pattern> RULES = List.of(
        Pattern.compile("(胸口|胸部|心前区).{0,6}(很痛|剧痛|剧烈疼痛|疼痛|痛).{0,12}"
            + "(呼吸困难|喘不上气|喘不过气)|(胸痛|胸闷).{0,12}"
            + "(呼吸困难|喘不上气|喘不过气)|chestpain.{0,30}"
            + "(difficultybreathing|troublebreathing|shortnessofbreath)"),
        Pattern.compile("失去意识|意识丧失|昏迷|不省人事|晕倒|无法唤醒|叫不醒|"
            + "unconscious|cannotwake|cannotbewoken"),
        Pattern.compile("口角歪斜|嘴角歪斜|说话含糊|言语不清|说话不清|一侧肢体.{0,4}无力|"
            + "一侧无力|偏瘫|半身不遂|面瘫|facialdroop|slurredspeech|onesidedweakness"),
        Pattern.compile("(严重|剧烈|非常|极度|十分|很|大口|不停|突然|快要).{0,6}"
            + "(呼吸困难|喘不上气|喘不过气|窒息)|(呼吸困难|喘不上气|喘不过气).{0,6}"
            + "(严重|剧烈|非常|极度|十分|很|快要窒息)|severe.{0,20}"
            + "(breathingdifficulty|shortnessofbreath)"),
        Pattern.compile("大量出血|出血不止|血流不止|失血过多|持续出血|"
            + "bleedingheavily|uncontrolledbleeding")
    );

    public EmergencyRule evaluate(String symptoms) {
        if (symptoms == null || symptoms.isBlank()) {
            return EmergencyRule.clear();
        }
        String normalized = normalize(symptoms);
        return RULES.stream().anyMatch(rule -> rule.matcher(normalized).find())
            ? EMERGENCY : EmergencyRule.clear();
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT)
            .replaceAll("[\\s\\p{Punct}]+", "");
    }
}
