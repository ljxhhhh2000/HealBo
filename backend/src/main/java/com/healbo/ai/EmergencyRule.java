package com.healbo.ai;

public record EmergencyRule(boolean emergency, String message) {
    public static EmergencyRule clear() {
        return new EmergencyRule(false, "");
    }
}
