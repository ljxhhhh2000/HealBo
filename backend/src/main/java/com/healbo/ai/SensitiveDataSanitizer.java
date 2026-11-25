package com.healbo.ai;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class SensitiveDataSanitizer {
    private static final Pattern PHONE = Pattern.compile("1[3-9]\\d{9}");
    private static final Pattern ID = Pattern.compile("\\d{17}[0-9Xx]");
    private static final Pattern NAME = Pattern.compile(
        "(我叫|我的名字是)\\s*\\p{IsHan}{2,4}?(?="
            + "(?:最近|今天|现在|目前|我想|我需要|我|想|需要|请|希望|预约|挂号|就诊|看病|问诊|"
            + "胃|腹|胸|心|头|晕|吐|泻|牙|咽|喉|鼻|寒|热|乏|累|睡|便|血|麻|木|酸|肿|痒|"
            + "视|听|呼|吸|气|急|喘|病|疼|痛|咳|嗽|发|烧|症状|不舒服|难受|持续|伴随|"
            + "轻|微|重|严重|剧烈|没|无|已|还|又|也|和|与|但|是|的|了|吗|呢|吧|啊|呀)"
            + "|\\p{P}|\\s|$)");
    private static final Pattern NAME_INTRODUCTION = Pattern.compile("(我叫|我的名字是)");
    private static final String AMBIGUOUS_NAME_REDACTION = "[内容可能包含姓名，已隐藏]";

    public String sanitize(String value) {
        String redacted = PHONE.matcher(ID.matcher(value).replaceAll("[身份证号已隐藏]"))
            .replaceAll("[手机号已隐藏]");
        Matcher introductions = NAME_INTRODUCTION.matcher(redacted);
        while (introductions.find()) {
            Matcher name = NAME.matcher(redacted);
            name.region(introductions.start(), redacted.length());
            if (!name.lookingAt()) {
                return AMBIGUOUS_NAME_REDACTION;
            }
        }
        return NAME.matcher(redacted).replaceAll("[姓名已隐藏]");
    }
}
