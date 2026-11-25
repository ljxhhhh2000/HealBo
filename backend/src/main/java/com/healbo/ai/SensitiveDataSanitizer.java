package com.healbo.ai;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class SensitiveDataSanitizer {
    private static final Pattern PHONE = Pattern.compile("1[3-9]\\d{9}");
    private static final Pattern ID = Pattern.compile("\\d{17}[0-9Xx]");
    private static final Pattern NAME = Pattern.compile(
        "(?:我叫|我的名字是)\\s*\\p{IsHan}{2,4}(?=\\p{P}|\\s|$)");
    private static final Pattern NAME_INTRODUCTION = Pattern.compile("(我叫|我的名字是)");
    public static final String AMBIGUOUS_NAME_REDACTION = "[内容可能包含姓名，已隐藏]";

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
