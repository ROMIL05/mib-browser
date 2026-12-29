package com.snmp.browser.util;

public final class IdParser {

    private IdParser() {}

    public static Long parseRequired(Object raw, String fieldName) {
        Long id = parseOptional(raw);
        if (id == null) {
            throw new IllegalArgumentException(fieldName + " must be a valid positive integer ID");
        }
        return id;
    }

    public static Long parseOptional(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Long l) {
            return l > 0 ? l : null;
        }
        if (raw instanceof Number n) {
            long val = n.longValue();
            return val > 0 ? val : null;
        }
        String str = raw.toString().trim();
        if (str.isEmpty()) {
            return null;
        }
        try {
            long val = Long.parseLong(str);
            return val > 0 ? val : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
