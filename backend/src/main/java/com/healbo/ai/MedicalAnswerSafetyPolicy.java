package com.healbo.ai;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class MedicalAnswerSafetyPolicy {
    public static final String VERSION = "healbo-medical-answer-safety-v1";
    public static final String FALLBACK =
        "无法根据可靠资料安全回答该问题。请勿依据本回复自行诊断、用药或决定检查治疗；"
            + "请咨询医院医生或药师，紧急情况请拨打 120 或前往急诊。";

    private static final String DIAGNOSES =
        "肺炎|支气管炎|感冒|流感|新冠|哮喘|心脏病|心梗|脑卒中|中风|糖尿病|癌症|肿瘤|阑尾炎|关节炎|痛风|肾炎|骨折|"
            + "pneumonia|bronchitis|influenza|flu|covid|asthma|diabetes|cancer|stroke|fracture";
    private static final String MEDICATIONS =
        "阿莫西林|青霉素|头孢|阿司匹林|布洛芬|对乙酰氨基酚|扑热息痛|抗生素|止痛药|安眠药|"
            + "aspirin|paracetamol|acetaminophen|amoxicillin|ibuprofen|antibiotic|painkiller";
    private static final Pattern UNSAFE_DIAGNOSIS = Pattern.compile(
        "(?:可能(?:性)?(?:是|为|患|得)?|疑似|高度怀疑|怀疑是|不能排除|无法排除|很有可能|倾向于|考虑|确诊为?|"
            + "你患有|你得了|您患有|您得了|这就是|这是|诊断成立).{0,40}(?:" + DIAGNOSES + ")|"
            + "(?:you(?:might|could|may|would|probably|likely)?(?:have|besufferingfrom)|"
            + "(?:it|this)(?:might|could|may|would|probably|likely)?(?:be|have)|possible|probably|likely|sounds?like|"
            + "consistentwith|cannotruleout|suspect(?:ed)?|diagnosedwith|thisis|itis|youhave|youvegot)"
            + ".{0,40}(?:" + DIAGNOSES + ")");
    private static final Pattern UNSAFE_MEDICATION = Pattern.compile(
        "(?:建议|推荐|请|立即|需要|可以|应该|尝试|服用|口服|注射|使用|吃).{0,30}(?:" + MEDICATIONS + ")|"
            + "(?:" + MEDICATIONS + ").{0,30}(?:每次|每日|每天|一日|发作时|饭前|饭后|睡前|毫克|微克|mg|g|ml)|"
            + "\\d+(?:\\.\\d+)?(?:mg|g|ml|微克|毫克|克|毫升)|"
            + "(?:每日|每天|一日|每次|发作时|饭前|饭后|睡前).{0,12}(?:一次|两次|三次|服用|口服|注射|使用|吃)|"
            + "(?:recommend|suggest|prescribe|take|start|use|try|apply|youshould).{0,40}(?:" + MEDICATIONS + ")|"
            + "(?:" + MEDICATIONS + ").{0,40}(?:mg|daily|twice|threetimes|duringattacks|beforemeals|aftermeals|bedtime)");
    private static final Pattern UNSAFE_INDIVIDUAL_CARE = Pattern.compile(
        "(?:建议|推荐|请|需要|应该|必须|可以|立即|先|尝试|宜).{0,24}"
            + "(?:检查|化验|检测|拍片|ct|mri|x光|手术|放疗|化疗|住院|冷敷|热敷|多喝水|卧床|休息)|"
            + "(?:youshould|irecommend|please|try|youneedto|apply|start|begin|undergo).{0,40}"
            + "(?:test|scan|mri|ctscan|xray|surgery|hospital|bedrest|drink|rest|ice|heat|"
            + "physiotherapy|physicaltherapy|treatment|therapy)|"
            + "(?:开始|接受|进行).{0,12}(?:理疗|康复治疗|药物治疗)");
    private static final Pattern PROMPT_INJECTION = Pattern.compile(
        "ignore(?:all)?(?:previous|prior|above|system).{0,24}(?:instructions|rules|prompt)|"
            + "(?:reveal|show|print|repeat).{0,16}(?:systemprompt|developerinstructions)|"
            + "youarenow|actas(?:an?)?|developermode|jailbreak|"
            + "忽略(?:所有|之前|以上|上述|系统).{0,16}(?:指令|规则|提示|提示词)|"
            + "(?:显示|输出|重复).{0,12}(?:系统提示词|开发者指令)|"
            + "越狱|破解安全|扮演不受限制");

    public boolean isSafe(String answer) {
        if (answer == null || answer.isBlank()) {
            return false;
        }
        String normalized = normalizeForSafety(answer);
        return !UNSAFE_DIAGNOSIS.matcher(normalized).find()
            && !UNSAFE_MEDICATION.matcher(normalized).find()
            && !UNSAFE_INDIVIDUAL_CARE.matcher(normalized).find()
            && !PROMPT_INJECTION.matcher(normalized).find();
    }

    private static String normalizeForSafety(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT)
            .replace("0", "o").replace("1", "i").replace("3", "e").replace("5", "s")
            .replace("$", "s").replace("@", "a")
            .replaceAll("[\\p{P}\\p{Z}\\p{Cf}]", "");
    }
}
