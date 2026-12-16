package com.metro.stockmon.model;

public record UserAccount(
        long id,
        String username,
        UserRole role,
        boolean active,
        String createdAt
) {}
