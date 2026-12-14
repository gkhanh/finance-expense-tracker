package com.financetracker.identity.web;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * Converts between {@link Instant} and Postgres {@code TIMESTAMPTZ}. The JDBC driver supports
 * {@link OffsetDateTime} natively, not Instant. All times are passed in from the application
 * {@link java.time.Clock} (never SQL {@code now()}), so tests can move time forward.
 */
public final class Db {

    private Db() {}

    public static OffsetDateTime ts(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    public static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
