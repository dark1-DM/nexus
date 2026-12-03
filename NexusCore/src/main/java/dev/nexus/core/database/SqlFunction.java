package dev.nexus.core.database;

import java.sql.SQLException;

/** A function that may throw {@link SQLException}. */
@FunctionalInterface
public interface SqlFunction<T, R> {
    R apply(T value) throws SQLException;
}
