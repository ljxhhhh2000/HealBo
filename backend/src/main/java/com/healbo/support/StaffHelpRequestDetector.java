package com.healbo.support;

import java.text.Normalizer;
import java.util.regex.Pattern;

public final class StaffHelpRequestDetector {
    private static final Pattern CHINESE_REQUEST = Pattern.compile(
        "(?:联系|找|转接|咨询|拜托|请求).{0,8}(?:人工客服|工作人员|医护人员|真人|人工|客服)");
    private static final Pattern CHINESE_DIRECT_REQUEST = Pattern.compile(
        "(?:我要|我想|需要|请)(?:帮我|帮忙|给我|为我)?(?:一位|一个|一名)?"
            + "(?:人工客服|工作人员|医护人员|真人|人工|客服)(?=$|[\\p{P}\\s])");
    private static final Pattern CHINESE_FOLLOW_UP = Pattern.compile(
        "(?:请|麻烦|希望|要求)(?:您)?(?:人工客服|工作人员|医护人员|真人|人工|客服).{0,8}"
            + "(?:回复|处理|帮助|协助)");
    private static final Pattern CHINESE_HUMAN_HELP = Pattern.compile(
        "(?:我需要人工帮助|转人工)(?=$|[\\p{P}\\s])");
    private static final Pattern ENGLISH_REQUEST = Pattern.compile(
        "(?:speak|talk|contact|help|assist|connect|transfer).{0,30}(?:human|staff|agent|customer support|support)");
    private static final Pattern ENGLISH_FOLLOW_UP = Pattern.compile(
        "(?:human|staff|agent|customer support).{0,30}(?:help|assist|support|speak|talk)");

    private StaffHelpRequestDetector() {}

    public static boolean requestsStaffHelp(String message) {
        return requestsImmediateStaffHelp(message) || requestsStaffHelpAfterTriage(message);
    }

    public static boolean requestsImmediateStaffHelp(String message) {
        return CHINESE_HUMAN_HELP.matcher(normalize(message)).find();
    }

    private static boolean requestsStaffHelpAfterTriage(String message) {
        String normalized = normalize(message);
        return CHINESE_REQUEST.matcher(normalized).find()
            || CHINESE_DIRECT_REQUEST.matcher(normalized).find()
            || CHINESE_FOLLOW_UP.matcher(normalized).find()
            || ENGLISH_REQUEST.matcher(normalized).find()
            || ENGLISH_FOLLOW_UP.matcher(normalized).find();
    }

    private static String normalize(String message) {
        if (message == null || message.isBlank()) {
            return "";
        }
        return Normalizer.normalize(message, Normalizer.Form.NFKC)
            .toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ")
            .replaceAll("(?:不要|不需要|不用|不想|无需|别|拒绝|如何|怎么|能否|是否)(?:再|帮我|给我)?"
                + "(?:转接?|找|联系|请求|咨询)?(?:人工客服|工作人员|医护人员|真人|人工|客服)", "");
    }
}
