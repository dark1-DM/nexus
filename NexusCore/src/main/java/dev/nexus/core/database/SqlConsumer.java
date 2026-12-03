package dev.nexus.core.database;

import java.sql.SQLException;

/** A consumer that may throw {@link SQLException}. */
@FunctionalInterface
public interface SqlConsumer<T> {
    void accept(T value) throws SQLException;
}
