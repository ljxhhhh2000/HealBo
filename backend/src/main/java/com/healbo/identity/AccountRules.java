package com.healbo.identity;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class AccountRules {
    public static final String EMAIL_PATTERN = "[^\\s@]+@[^\\s@]+\\.[^\\s@]+";

    private AccountRules() {}

    public static boolean phone(String value) {
        return value != null && value.matches("\\+86[0-9]{11}");
    }

    public static boolean email(String value) {
        return value != null && value.length() <= 254 && value.matches(EMAIL_PATTERN);
    }

    public static void checkPassword(String value) {
        if (value == null || value.codePointCount(0, value.length()) < 8
                || value.codePointCount(0, value.length()) > 13
                || !value.matches("(?s).*[a-zA-Z].*") || !value.matches("(?s).*[0-9].*")
                || !value.matches("(?s).*[!.].*")) {
            throw invalid("密码须为 8–13 个字符，包含英文字母、数字及英文 ! 或 .");
        }
    }

    public static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
