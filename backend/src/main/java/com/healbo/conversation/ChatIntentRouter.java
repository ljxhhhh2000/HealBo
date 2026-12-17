package com.healbo.conversation;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

final class ChatIntentRouter {
    enum Intent { GREETING, HELP, GENERAL, HOSPITAL, TRIAGE, CLARIFY, OFF_TOPIC }

    record Part(Intent intent, String text, String topic, String reply) {}

    private static final Pattern GREETING = Pattern.compile("^(?:你好|您好|嗨|哈喽|早上好|晚上好|hello|hi)[呀啊哦哈，,\\s]*$");
    private static final Pattern LEADING_GREETING = Pattern.compile("^(?:你好|您好|嗨|哈喽)[呀啊哦哈]*[，,\\s]+");
    private static final Pattern HELP = Pattern.compile("^healbo$|healbo.{0,12}(?:能做什么|用法|使用|功能|怎么(?:用|看|查|预约|取消|操作)|如何(?:使用|预约|取消))|(?:怎么|如何).{0,8}(?:使用|用)\\s*healbo|你(?:能做什么|有什么功能|怎么用|是谁)|(?:怎么|如何).{0,5}(?:用|使用)(?:这个|本)(?:系统|平台|软件)|(?:这个|本)(?:系统|平台|软件).{0,8}(?:怎么用|如何使用)|预约按钮|在哪里点");
    private static final Pattern GENERAL = Pattern.compile("什么是|是什么|是什么意思|什么叫|有什么区别|如何区分|科普|是什么意思|(?:常见|一般|通常).{0,12}(?:原因|症状|表现|注意|流程)|如何预防|怎么预防");
    private static final Pattern HEALTH = Pattern.compile("挂号|预约|门诊|急诊|就医|就诊|就诊卡|医院|科室|医生|护士|医保|体检|检查|检验|报告|复诊|住院|出院|转诊|健康|疾病|症状|疫苗|手术|药|血压|血糖|睡眠|睡不着|饮食|发烧|发热|过敏|高血压|糖尿病|感冒|感染|疼痛|咳嗽|头痛|腹泻|腹痛|咽痛");
    private static final String HOSPITAL_REF = "(?:本院|贵院|该院|院内|院方|这(?:家|个|里)医院|我们(?:这边|的)?医院|咱们医院|你们(?:医院)?|医院(?:的|里)?(?:门诊|周末|周六|周日|挂号|预约|取报告|地址|电话|几点|有|可以))";
    private static final Pattern HOSPITAL = Pattern.compile(HOSPITAL_REF);
    private static final Pattern LOCAL_DETAIL = Pattern.compile("几点|什么时候|时间|周[末一二三四五六日天]|星期|节假日|今天|明天|工作日|休息日|提前.{0,9}(?:天|小时|预约|挂号)|在哪|哪里|多少钱|收费|电话|地址|能否|可以|有没有|有哪些|开放|排班|流程|规则|规定|政策|怎么|如何");
    private static final Pattern TIME = Pattern.compile("周末|周[一二三四五六日天]|星期[一二三四五六日天]|节假日|工作日|休息日|今天|明天|后天|上午|下午|晚上");
    private static final Pattern FOLLOW_UP = Pattern.compile("^(?:那|还有呢|另外呢|这个呢|接下来呢)|^(?:周末|周[一二三四五六日天]|工作日|节假日|明天|今天)(?:呢|可以吗|可以|行吗|有吗|能吗)$|^那?几点(?:呢|开始|结束|开门|关门)?$");
    private static final Pattern TRIAGE_REQUEST = Pattern.compile("(?:挂|看|选|去|什么|哪个|哪一).{0,8}(?:什么科|哪个科|哪一科|哪科|科室)|挂什么科|找哪个医生|分诊");
    private static final Pattern PERSON = Pattern.compile("我|本人|孩子|宝宝|家人|家里人|父亲|母亲|老人|患者|他|她|自己|感觉|最近|这几天|一直");
    private static final Pattern SYMPTOM = Pattern.compile("咳嗽|咳痰|发烧|发热|高烧|低烧|头痛|头疼|头晕|眩晕|腹痛|肚子痛|肚子疼|胃痛|胃疼|腹泻|拉肚子|恶心|呕吐|嗓子疼|嗓子痛|喉咙疼|喉咙痛|咽痛|咽喉痛|鼻塞|流鼻涕|皮疹|红疹|瘙痒|皮肤痒|胸痛|胸闷|心慌|心悸|乏力|腰痛|背痛|关节(?:疼痛|痛|肿)|腿疼|牙痛|牙疼|耳痛|耳鸣|尿痛|尿频|便秘|出血|肿胀|气喘|呼吸困难|失眠|睡不着|不舒服|不适");
    private static final Pattern DETAIL = Pattern.compile("(?:[0-9]+|[一二两三四五六七八九十几半]+)\\s*(?:分钟|小时|天|日|周|星期|月|年)(?:了)?|持续|越来越|反复|轻微|中度|严重|剧烈|伴有|同时|还伴|(?:[3-4][0-9](?:\\.[0-9]+)?)\\s*(?:度|℃)");
    private static final Pattern SYMPTOM_FOLLOW_UP = Pattern.compile("^(?:那|已经|大概|有|还|也|我还|我也|主要|持续|从|是|[0-9一二两三四五六七八九十几半])");
    private static final Pattern OFF_TOPIC = Pattern.compile("游戏|攻略|股票|炒股|基金收益|足彩|球赛|明星八卦|旅游攻略|写.{0,12}(?:小说|诗|歌|剧本)|讲笑话|作业答案|影视推荐|菜谱|天气预报");
    private static final Pattern SEPARATOR = Pattern.compile("[。！？!?；;\\r\\n]+|[，,]?\\s*(?:另外|顺便(?:问一下)?|还想问)\\s*|[，,、和及]\\s*(?=" + HOSPITAL_REF + ")");
    private static final List<Topic> TOPICS = List.of(
        new Topic("取报告", Pattern.compile("取报告|领报告|查报告|报告领取|报告(?:怎么|在哪|什么时候)")),
        new Topic("医保报销", Pattern.compile("医保|报销|结算|社保")),
        new Topic("就诊材料", Pattern.compile("材料|证件|带什么|携带|就诊卡")),
        new Topic("医院联系方式", Pattern.compile("电话|联系方式|地址|医院在哪")),
        new Topic("门诊挂号", Pattern.compile("挂号|取号")),
        new Topic("预约", Pattern.compile("预约|取消预约")),
        new Topic("医生排班", Pattern.compile("出诊|排班|停诊|哪个医生|有哪些医生")),
        new Topic("科室", Pattern.compile("科室|开设|哪个科|内科|外科")),
        new Topic("门诊", Pattern.compile("门诊|就诊|就医|营业|开放|开门")));

    List<Part> route(String message, MessageDocument previousUser) {
        String text = normalize(message);
        List<Part> parts = new ArrayList<>();
        for (String rawPart : SEPARATOR.split(text)) {
            String part = rawPart.strip().replaceFirst("^但(?:是)?", "").strip();
            if (part.isBlank()) {
                continue;
            }
            Part decision = classify(part, previousUser);
            if (!parts.isEmpty() && isDetailContinuation(decision, parts.getLast())) {
                Part previous = parts.removeLast();
                parts.add(symptoms(previous.text() + "，" + part));
            } else {
                parts.add(decision);
            }
        }
        if (parts.size() > 1) {
            parts.removeIf(part -> part.intent() == Intent.GREETING || part.intent() == Intent.OFF_TOPIC);
        }
        return parts.isEmpty() ? List.of(fixed(Intent.OFF_TOPIC, text,
            "我可以帮你了解就医、挂号和健康科普。你有什么就医相关的问题？")) : List.copyOf(parts);
    }

    private Part classify(String text, MessageDocument previousUser) {
        if (GREETING.matcher(text).matches()) {
            return fixed(Intent.GREETING, text, "你好，我是 Healbo 就医助手。你有什么就医相关的问题？");
        }
        text = LEADING_GREETING.matcher(text).replaceFirst("").strip();
        boolean health = matches(HEALTH, text) || matches(SYMPTOM, text);
        boolean general = matches(GENERAL, text);
        boolean explicitHospital = matches(HOSPITAL, text);
        String topic = primaryTopic(text);
        if (matches(OFF_TOPIC, text) && (!health || !general && topic == null)) {
            return fixed(Intent.OFF_TOPIC, text, "我可以帮你了解就医、挂号和健康科普。你有什么就医相关的问题？");
        }
        if (topic == null && matches(FOLLOW_UP, text)) {
            List<String> previousTopics = previousTopics(previousUser);
            if (previousTopics.size() == 1) {
                topic = previousTopics.getFirst();
                var time = TIME.matcher(text);
                String subject = "本院" + (time.find() ? time.group() : "") + topic;
                String query = text.contains("几点") ? subject + "是几点？" : subject + "安排是什么？";
                return hospital(query, topic);
            }
            if (previousTopics.size() > 1) {
                return fixed(Intent.CLARIFY, text, "你想继续问" + String.join("还是", previousTopics) + "？");
            }
            String previousSymptoms = symptomContext(previousUser);
            if (!previousSymptoms.isBlank() && matches(DETAIL, text)) {
                return symptoms(previousSymptoms + "，" + text);
            }
            return fixed(Intent.CLARIFY, text, "你想继续问哪一项安排？");
        }
        String previousSymptoms = symptomContext(previousUser);
        if (!previousSymptoms.isBlank() && !explicitHospital && !general && (matches(TRIAGE_REQUEST, text)
                || matches(SYMPTOM_FOLLOW_UP, text) && (matches(SYMPTOM, text) || matches(DETAIL, text)))) {
            return symptoms(previousSymptoms + "，" + text);
        }
        if (matches(TRIAGE_REQUEST, text) && (!general || matches(PERSON, text))) {
            return symptoms(text);
        }
        if (matches(HELP, text)) {
            return fixed(Intent.HELP, text, "你可以在 Healbo 咨询就医流程、按科室查看号源并预约。选择号源后请查看预约预览，再确认提交；已有预约可在「我的预约」查看。");
        }
        if ((explicitHospital && topic != null && (!general || matches(LOCAL_DETAIL, text)))
                || (topic != null && !general && matches(LOCAL_DETAIL, text) && !matches(TRIAGE_REQUEST, text)
                    && (!matches(PERSON, text) || !matches(SYMPTOM, text)))) {
            return hospital(text, topic);
        }
        if (general && health && !(matches(PERSON, text) && matches(SYMPTOM, text))) {
            return new Part(Intent.GENERAL, text, null, null);
        }
        if (matches(TRIAGE_REQUEST, text)
                || (matches(SYMPTOM, text) && (!general || matches(PERSON, text)))) {
            return symptoms(text);
        }
        if (health && !explicitHospital) {
            return new Part(Intent.GENERAL, text, null, null);
        }
        if (explicitHospital) {
            return fixed(Intent.CLARIFY, text, "你想查询本院的哪项信息？");
        }
        return fixed(Intent.OFF_TOPIC, text, "我可以帮你了解就医、挂号和健康科普。你有什么就医相关的问题？");
    }

    private static boolean isDetailContinuation(Part current, Part previous) {
        return (previous.intent() == Intent.TRIAGE || "症状".equals(previous.topic()))
            && current.intent() != Intent.HOSPITAL && current.intent() != Intent.GENERAL
            && current.intent() != Intent.HELP && matches(SYMPTOM_FOLLOW_UP, current.text())
            && (matches(DETAIL, current.text()) || matches(SYMPTOM, current.text()));
    }

    private static Part symptoms(String text) {
        boolean hasSpecificSymptom = SYMPTOM.matcher(text).results()
            .map(result -> result.group()).anyMatch(symptom -> !List.of("不舒服", "不适").contains(symptom));
        boolean detailed = matches(DETAIL, text)
            || SYMPTOM.matcher(text).results().map(result -> result.group()).distinct().limit(2).count() == 2;
        return hasSpecificSymptom && detailed ? new Part(Intent.TRIAGE, text, "症状", null)
            : new Part(Intent.CLARIFY, text, "症状", hasSpecificSymptom
                ? "这种不适持续多久了？还有其他伴随症状吗？"
                : "你主要哪里不舒服？这种不适持续多久了？");
    }

    private static Part hospital(String text, String topic) {
        var time = TIME.matcher(text);
        String when = time.find() ? time.group() : "";
        String item = switch (topic) {
            case "门诊挂号" -> when + "挂号安排";
            case "预约" -> text.contains("提前") ? "可提前预约的天数" : when + "预约安排";
            case "取报告" -> when + "取报告安排";
            default -> when + topic + "信息";
        };
        return new Part(Intent.HOSPITAL, text, topic, "暂时查不到本院" + item);
    }

    private static List<String> previousTopics(MessageDocument previous) {
        Map<String, Object> metadata = previous == null ? Map.of() : previous.getMetadata();
        if (metadata != null && metadata.get("hospitalTopics") instanceof List<?> topics) {
            return topics.stream().filter(String.class::isInstance).map(String.class::cast).toList();
        }
        if (previous == null) {
            return List.of();
        }
        return Arrays.stream(SEPARATOR.split(normalize(previous.getContent())))
            .filter(part -> matches(HOSPITAL, part) || !matches(GENERAL, part) && matches(LOCAL_DETAIL, part))
            .flatMap(part -> hospitalTopics(part).stream()).distinct().toList();
    }

    static List<String> hospitalTopics(String text) {
        String normalized = text.replace("预约挂号", "挂号");
        List<String> topics = TOPICS.stream().filter(topic -> matches(topic.pattern(), normalized))
            .map(Topic::label).toList();
        return topics.size() > 1 ? topics.stream().filter(topic -> !topic.equals("门诊")).toList() : topics;
    }

    private static String symptomContext(MessageDocument previous) {
        if (previous != null && previous.getMetadata() != null
                && previous.getMetadata().get("symptomContext") instanceof String context) {
            return context;
        }
        return "";
    }

    private static String primaryTopic(String text) {
        return TOPICS.stream().filter(topic -> matches(topic.pattern(), text))
            .findFirst().map(Topic::label).orElse(null);
    }

    private static Part fixed(Intent intent, String text, String reply) {
        return new Part(intent, text, null, reply);
    }

    private static boolean matches(Pattern pattern, String text) {
        return pattern.matcher(text).find();
    }

    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).strip();
    }

    private record Topic(String label, Pattern pattern) {}
}
