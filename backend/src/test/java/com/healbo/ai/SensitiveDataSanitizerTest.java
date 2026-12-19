package com.healbo.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SensitiveDataSanitizerTest {
    @org.junit.jupiter.api.Test
    void removesLabelledNamesAndFormattedPhone() {
        org.assertj.core.api.Assertions.assertThat(new SensitiveDataSanitizer()
            .sanitize("姓名：张三，电话１３８ ００００-００００，咳嗽三天"))
            .doesNotContain("张三", "138", "１３８").contains("咳嗽三天");
    }

    private final SensitiveDataSanitizer sanitizer = new SensitiveDataSanitizer();

    @Test
    void hidesPhoneIdentityCardAndSelfIntroducedName() {
        String input = "我叫测试患者，手机号是13900000000，身份证号是110101199001010000，想预约内科。";

        assertThat(sanitizer.sanitize(input)).isEqualTo(
            "[姓名已隐藏]，手机号是[手机号已隐藏]，身份证号是[身份证号已隐藏]，想预约内科。");
    }

    @Test
    void hidesLowercaseIdentityCardSuffix() {
        assertThat(sanitizer.sanitize("证件编号11010119900101000x")).isEqualTo(
            "证件编号[身份证号已隐藏]");
    }

    @Test
    void hidesPunctuationDelimitedNameAndPreservesFollowingSymptoms() {
        assertThat(sanitizer.sanitize("我叫张三，最近胃部不适。"))
            .isEqualTo("[姓名已隐藏]，最近胃部不适。");
    }

    @Test
    void hidesWhitespaceDelimitedNameAndPreservesFollowingSymptoms() {
        assertThat(sanitizer.sanitize("我的名字是张三 最近胃部不适"))
            .isEqualTo("[姓名已隐藏] 最近胃部不适");
    }

    @Test
    void hidesAmbiguousUnpunctuatedIntroductionInsteadOfGuessingNameBoundary() {
        assertThat(sanitizer.sanitize("我叫张三最近胃部不适"))
            .isEqualTo("[内容可能包含姓名，已隐藏]");
    }

    @Test
    void doesNotTurnSkinItchingIntoMalformedRedactedSymptomText() {
        String sanitized = sanitizer.sanitize("我叫张三皮肤痒");

        assertThat(sanitized).isEqualTo("[内容可能包含姓名，已隐藏]")
            .doesNotContain("[姓名已隐藏]痒");
    }

    @Test
    void preservesEyePainWhenThereIsNoNameIntroduction() {
        assertThat(sanitizer.sanitize("眼睛疼"))
            .isEqualTo("眼睛疼")
            .contains("眼睛");
    }

    @Test
    void hidesNameAtEndOfInput() {
        assertThat(sanitizer.sanitize("我叫张三"))
            .isEqualTo("[姓名已隐藏]");
    }

    @Test
    void hidesTwoAndFourCharacterChineseNames() {
        assertThat(sanitizer.sanitize("我叫李雷，想预约内科。"))
            .isEqualTo("[姓名已隐藏]，想预约内科。");
        assertThat(sanitizer.sanitize("我的名字是欧阳娜娜，想预约内科。"))
            .isEqualTo("[姓名已隐藏]，想预约内科。");
    }

    @Test
    void hidesWholeAmbiguousIntroductionWithExtraHanCharacters() {
        assertThat(sanitizer.sanitize("我叫欧阳娜娜啊，想预约内科。"))
            .isEqualTo("[内容可能包含姓名，已隐藏]");
    }

    @Test
    void hidesAmbiguousUnpunctuatedIntroductionWithSentencePunctuation() {
        assertThat(sanitizer.sanitize("我叫张三最近胃部不适。"))
            .isEqualTo("[内容可能包含姓名，已隐藏]");
    }

    @Test
    void hidesWholeAmbiguousIntroductionBeforeLaterAppointmentPunctuation() {
        assertThat(sanitizer.sanitize("我叫张三最近胃部不适，想预约内科。"))
            .isEqualTo("[内容可能包含姓名，已隐藏]");
    }

    @Test
    void preservesTextWithoutSensitiveData() {
        String input = "最近胃部不适，想了解内科就诊流程。";

        assertThat(sanitizer.sanitize(input)).isEqualTo(input);
    }
}
