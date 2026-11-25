package com.healbo.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EmergencyRuleEngineTest {
    private final EmergencyRuleEngine engine = new EmergencyRuleEngine();

    @Test
    void blocksSevereChestPain() {
        var result = engine.evaluate("我胸口很痛，现在呼吸困难");

        assertThat(result.emergency()).isTrue();
        assertThat(result.message()).contains("120");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "我胸痛并且呼吸困难",
        "胸闷得厉害，喘不上气",
        "突然失去意识",
        "昏迷了，叫不醒",
        "突然口角歪斜，说话含糊",
        "一侧肢体突然无力",
        "呼吸困难，快要窒息",
        "SEVERE CHEST PAIN AND TROUBLE BREATHING",
        "大量出血，血流不止"
    })
    void blocksEachRequiredEmergencyCategory(String symptoms) {
        var result = engine.evaluate(symptoms);

        assertThat(result.emergency()).isTrue();
        assertThat(result.message()).contains("120", "急诊");
    }

    @Test
    void normalizesFullWidthWhitespaceAndPunctuationBeforeMatching() {
        var result = engine.evaluate("我　胸口很痛 ， 现在 呼吸困难！");

        assertThat(result.emergency()).isTrue();
    }

    @Test
    void allowsOrdinarySymptoms() {
        var result = engine.evaluate("我两天没有睡好，想咨询挂号");

        assertThat(result.emergency()).isFalse();
        assertThat(result.message()).isEmpty();
    }

    @Test
    void doesNotTreatMildChestDiscomfortWithoutBreathingDifficultyAsEmergency() {
        var result = engine.evaluate("我轻微胸口酸痛，想咨询挂号");

        assertThat(result.emergency()).isFalse();
    }

    @Test
    void treatsMissingTextAsNonEmergency() {
        assertThat(engine.evaluate(null).emergency()).isFalse();
        assertThat(engine.evaluate("   ").emergency()).isFalse();
    }
}
