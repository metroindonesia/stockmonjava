package com.metro.stockmon.model;

public enum UserRole {
    Admin,
    Commercial,
    Operation;

    public static UserRole fromString(String value) {
        if (value == null) return Operation;
        for (UserRole r : values()) {
            if (r.name().equalsIgnoreCase(value.trim())) {
                return r;
            }
        }
        throw new IllegalArgumentException("Invalid role: " + value + ". Allowed: Admin, Commercial, Operation");
    }
}
