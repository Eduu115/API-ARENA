package com.apiarena.authservice.model.services;

import java.time.LocalDateTime;

/** Who belongs to the alpha: every account created before it ends. */
final class AlphaSeason {

    /** Null while the alpha is open. Set the closing date (UTC) here when it ends. */
    private static final LocalDateTime END = null;

    private AlphaSeason() {
    }

    static boolean includes(LocalDateTime accountCreatedAt) {
        return includes(accountCreatedAt, END);
    }

    static boolean includes(LocalDateTime accountCreatedAt, LocalDateTime end) {
        return accountCreatedAt != null && (end == null || accountCreatedAt.isBefore(end));
    }
}
