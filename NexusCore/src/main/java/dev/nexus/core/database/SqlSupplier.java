package dev.nexus.core.database;

import java.sql.SQLException;

/** A unit of database work that returns a value and may throw {@link SQLException}. */
@FunctionalInterface
public interface SqlSupplier<T> {
    T get() throws SQLException;
}
