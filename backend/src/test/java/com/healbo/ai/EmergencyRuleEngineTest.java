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
        "大量出血，血流不止",
        "我胸口剧痛，没有呼吸困难",
        "胸痛很严重",
        "胸口疼得受不了",
        "chest pain is severe",
        "我胸闷，并且呼吸困难",
        "胸闷，呼吸困难",
        "胸口痛，放射到左臂和后背",
        "胸口剧痛，疼到左肩",
        "右边手脚突然没力",
        "血一直流，止不住",
        "无法叫醒病人",
        "severe chest pain",
        "severe chest pain radiating to the left arm and back",
        "cannot wake the patient",
        "the patient is in a coma",
        "不能叫醒病人",
        "the bleeding will not stop",
        "shortness of breath and chest tightness",
        "chest tightness with shortness of breath",
        "chest tightness and shortness of breath",
        "short of breath with a tight chest",
        "sudden weakness on one side",
        "weakness on one side that started suddenly",
        "one-sided weakness of sudden onset",
        "bleeding that cannot be stopped",
        "the bleeding cannot be controlled",
        "cannot stop the bleeding",
        "the patient cannot be woken",
        "the patient is difficult to wake",
        "really bad chest pain",
        "chest pain that is unbearable",
        "chest pain with radiation to the left arm",
        "radiating to the left arm with chest pain",
        "pain in the chest that spreads to the back"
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

    @ParameterizedTest
    @ValueSource(strings = {
        "我没有失去意识，也没有昏迷",
        "三个月前晕倒过，现在已恢复",
        "我没有出现严重呼吸困难",
        "我没有胸闷，今天有呼吸困难",
        "否认胸部剧痛，目前只是轻微咳嗽",
        "胸痛不严重，只是轻微不适",
        "胸口疼痛不太严重",
        "三个月前有过严重胸痛，现在已缓解",
        "无胸痛，无呼吸困难",
        "无严重胸痛",
        "患者无昏迷，无右侧肢体无力",
        "no chest pain and no shortness of breath",
        "denies loss of consciousness and coma",
        "had severe chest pain three months ago and has recovered",
        "I had severe chest pain but it has resolved",
        "I do not have severe chest pain",
        "I have never experienced loss of consciousness",
        "胸口剧痛已经好了"
    })
    void doesNotFlagExplicitlyNegatedOrResolvedHistoricalSymptoms(String symptoms) {
        var result = engine.evaluate(symptoms);

        assertThat(result.emergency()).isFalse();
        assertThat(result.message()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "我没有失去意识，但右边手脚突然没力",
        "没有呼吸困难，但胸口剧痛",
        "否认昏迷，目前仍无法叫醒",
        "不确定是否失去意识",
        "以前晕倒过，今天又晕倒了",
        "三个月前晕倒过、今天右边手脚突然没力",
        "胸痛已经消失且右边手脚突然没力",
        "胸痛已缓解且右边手脚突然没力",
        "胸痛已经消失并且右边手脚突然没力",
        "胸痛已缓解、同时右边手脚突然没力",
        "无胸痛，同时右边手脚突然没力",
        "no chest pain and sudden weakness on one side",
        "I had severe chest pain three months ago and now have sudden weakness on one side",
        "the chest pain has resolved and the right side is suddenly weak"
    })
    void keepsClauseBoundariesAndEscalatesUncertainOrCurrentSymptoms(String symptoms) {
        var result = engine.evaluate(symptoms);

        assertThat(result.emergency()).isTrue();
        assertThat(result.message()).contains("120");
    }

    @Test
    void treatsMissingTextAsNonEmergency() {
        assertThat(engine.evaluate(null).emergency()).isFalse();
        assertThat(engine.evaluate("   ").emergency()).isFalse();
    }
}
