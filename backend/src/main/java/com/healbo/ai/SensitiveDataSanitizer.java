package com.healbo.ai;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class SensitiveDataSanitizer {
    private static final Pattern PHONE = Pattern.compile("(?:\\+?86[\\p{Zs}\\t-]*)?1[3-9](?:[\\p{Zs}\\t-]*\\d){9}");
    private static final Pattern ID = Pattern.compile("\\d(?:[\\p{Zs}\\t-]*\\d){16}[\\p{Zs}\\t-]*[0-9Xx]");
    private static final Pattern NAME = Pattern.compile(
        "(?:我叫|我的名字是|姓名(?:是|[：:])?|患者名(?:是|[：:])?)\\s*\\p{IsHan}{2,4}(?=\\p{P}|\\s|$)");
    private static final Pattern NAME_INTRODUCTION = Pattern.compile("(我叫|我的名字是|姓名(?:是|[：:])?|患者名(?:是|[：:])?)");
    public static final String AMBIGUOUS_NAME_REDACTION = "[内容可能包含姓名，已隐藏]";

    public String sanitize(String value) {
        value = value.chars().collect(StringBuilder::new,
            (b, c) -> b.append((char) (c >= '０' && c <= '９' ? c - '０' + '0' : c)),
            StringBuilder::append).toString();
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
