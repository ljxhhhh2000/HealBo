package com.healbo.ai;

import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class SensitiveDataSanitizer {
    private static final Pattern PHONE = Pattern.compile("1[3-9]\\d{9}");
    private static final Pattern ID = Pattern.compile("\\d{17}[0-9Xx]");
    private static final Pattern NAME = Pattern.compile("(我叫|我的名字是)[^，。！？\\s]{1,20}");

    public String sanitize(String value) {
        return NAME.matcher(PHONE.matcher(ID.matcher(value).replaceAll("[身份证号已隐藏]"))
            .replaceAll("[手机号已隐藏]"))
            .replaceAll("[姓名已隐藏]");
    }
}
