package dev.nexus.profiles;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Table {@code profile_data}: bio, privacy and the showcase items (base64, one per line). Stats live with their owners. */
public final class ProfileStore {

    public record Row(String bio, Privacy privacy, List<String> showcase) {
    }

    private final DatabaseService db;
    private final String table;

    public ProfileStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("profile_data");
        db.migrate("profiles", List.of(Migration.of(1, "create profile table", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " (uuid CHAR(36) NOT NULL PRIMARY KEY, bio VARCHAR(255) NOT NULL, privacy VARCHAR(12) NOT NULL, "
                        + "showcase TEXT NOT NULL)"))));
    }

    public CompletableFuture<java.util.Optional<Row>> get(UUID id) {
        return db.selectOneAsync("SELECT bio, privacy, showcase FROM " + table + " WHERE uuid = ?", rs -> {
            String sc = rs.getString(3);
            List<String> items = sc == null || sc.isBlank() ? List.of() : new ArrayList<>(Arrays.asList(sc.split("\n")));
            return new Row(rs.getString(1), Privacy.parse(rs.getString(2), Privacy.PUBLIC), items);
        }, id.toString());
    }

    public CompletableFuture<Void> save(UUID id, Row row) {
        return db.transactionAsync(c -> {
            try (var st = c.prepareStatement("DELETE FROM " + table + " WHERE uuid = ?")) {
                st.setString(1, id.toString());
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + table + " (uuid, bio, privacy, showcase) VALUES (?,?,?,?)")) {
                st.setString(1, id.toString());
                st.setString(2, row.bio());
                st.setString(3, row.privacy().name());
                st.setString(4, String.join("\n", row.showcase()));
                st.executeUpdate();
            }
            return (Void) null;
        });
    }
}
