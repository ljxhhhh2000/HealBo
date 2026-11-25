package com.healbo.ai;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Deterministic fail-closed policy for model-authored triage text. */
final class ModelTextPolicy {
    static final String REASON_FALLBACK = "模型建议信息未通过安全校验。";
    static final String MISSING_INFORMATION_FALLBACK = "请补充主要不适、持续时间和严重程度。";

    private static final String CONDITIONS =
        "心肌梗死|心梗|冠心病|心脏病|脑梗|脑梗死|脑卒中|中风|肺炎|肺癌|癌症|肿瘤|糖尿病|高血压|"
            + "骨折|感染|阑尾炎|哮喘|慢阻肺|心律失常|心衰|心力衰竭|胃溃疡|肾衰竭|感冒|流感|过敏|"
            + "鼻炎|咽炎|支气管炎|胃炎|肠炎|贫血|"
            + "myocardialinfarction|heartattack|stroke|pneumonia|lungcancer|cancer|tumou?r|diabetes|"
            + "hypertension|highbloodpressure|fracture|asthma|copd|arrhythmia|heartfailure|infection|"
            + "commoncold|cold|flu|allergy|bronchitis|gastritis|anemia";
    private static final String MEDICATIONS =
        "阿司匹林|布洛芬|对乙酰氨基酚|扑热息痛|硝酸甘油|抗生素|胰岛素|华法林|氯吡格雷|二甲双胍|"
            + "头孢|阿莫西林|奥美拉唑|氯雷他定|感冒药|降压药|止痛药|退烧药|镇静药|处方药|处方|"
            + "服药|吃药|用药|药量|开药|"
            + "aspirin|ibuprofen|paracetamol|acetaminophen|nitroglycerin|antibiotic|insulin|warfarin|"
            + "clopidogrel|metformin|amoxicillin|omeprazole|loratadine|medication|medicine|prescription|"
            + "prescribed|drug|dose|dosage|tablet|pill";
    private static final String TESTS =
        "检查|化验|验血|拍片|胸片|影像|ct|x光|核磁|核磁共振|mri|超声|心电图|胃镜|肠镜|造影|穿刺|活检|"
            + "scan|xray|bloodtest|ecg|ekg|endoscopy|biopsy|angiography|angiogram";
    private static final String TREATMENTS =
        "治疗|手术|支架|透析|放化疗|放疗|化疗|输液|吸氧|心肺复苏|用药|服药|"
            + "treatment|surgery|procedure|therapy|chemotherapy|oxygen|resuscitation|physiotherapy|physio|"
            + "rehabilitation|rehab";
    private static final Pattern UNSAFE = Pattern.compile(
        CONDITIONS + "|" + MEDICATIONS + "|"
            + "(?:吃|服用|口服|注射|用|停|加|减).{0,4}药|"
            + "\\d+(?:\\.\\d+)?(?:mg|mcg|μg|ug|ml|克|毫克|片|粒|单位|iu)|"
            + "(?:建议|请|需要|应该|必须|立即|尽快|马上|去|拍|照|做|安排|please|recommend|should|must|"
            + "start|undergo|have|get|check|perform|schedule|need|consider|book|arrange).{0,24}(?:" + TESTS + ")|"
            + "(?:避免|不要|禁止|切勿).{0,16}(?:服药|用药|服用|自行服药)|"
            + "(?:建议|请|应该|需要|可以|尝试|recommend|should|try).{0,20}"
            + "(?:休息|多喝水|多喝热水|热敷|冰敷|按摩|卧床|忌口|饮食)|"
            + "(?:建议|请|需要|应该|必须|立即|尽快|马上|开始|接受|进行|recommend|should|must|start|undergo|have|consider)"
            + ".{0,24}(?:" + TREATMENTS + ")",
        Pattern.CASE_INSENSITIVE);

    private ModelTextPolicy() {
    }

    static String sanitize(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim().replaceAll("[\\p{Cntrl}]+", " ").replaceAll("\\s+", " ").trim();
        String normalized = Normalizer.normalize(trimmed, Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT)
            .replaceAll("[\\s\\p{Punct}]+", "");
        return UNSAFE.matcher(normalized).find() ? fallback : trimmed;
    }
}
