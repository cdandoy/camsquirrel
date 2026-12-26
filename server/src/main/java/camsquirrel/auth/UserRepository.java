package camsquirrel.auth;

import camsquirrel.Database;
import camsquirrel.InputException;
import jakarta.inject.Singleton;
import org.jspecify.annotations.Nullable;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Singleton
class UserRepository {
    static final String SELECT = """
            SELECT u.*, (SELECT group_concat(camera_id) FROM user_camera c WHERE c.user_id = u.id) AS cameras FROM app_user u
            """;
    static final Database.Row<User> ROW = rs -> {
        String cameras = rs.getString("cameras");
        return new User(rs.getLong("id"), rs.getString("name"), rs.getBoolean("admin"), rs.getBoolean("all_cameras"),
                cameras == null ? Set.of() : Set.of(cameras.split(",")));
    };

    private final Database database;

    UserRepository(Database database) {
        this.database = database;
    }

    boolean isEmpty() {
        return database.query(rs -> 1, "SELECT 1 FROM app_user LIMIT 1").isEmpty();
    }

    List<User> all() {
        return database.query(ROW, SELECT + "ORDER BY name");
    }

    Optional<User> find(long id) {
        return database.query(ROW, SELECT + "WHERE id = ?", id).stream().findFirst();
    }

    Optional<User> find(String name) {
        return database.query(ROW, SELECT + "WHERE name = ?", name).stream().findFirst();
    }

    @Nullable String password(String name) {
        return database.query(rs -> rs.getString(1), "SELECT password FROM app_user WHERE name = ?", name).stream().findFirst().orElse(null);
    }

    static String checkedName(@Nullable String name) {
        String trimmed = name == null ? "" : name.strip();
        if (trimmed.isEmpty() || trimmed.length() > 40 || trimmed.chars().anyMatch(Character::isISOControl)) {
            throw new InputException("Enter a name of 1 to 40 characters.");
        }
        return trimmed;
    }

    /** Fails if there is a user: of two people who create the first account at the same time, only one succeeds. */
    User insertFirst(String name, String passwordHash) {
        return insert(name, passwordHash, Permissions.ADMIN, true);
    }

    User insert(String name, String passwordHash, Permissions permissions) {
        return insert(name, passwordHash, permissions, false);
    }

    private User insert(String name, String passwordHash, Permissions permissions, boolean first) {
        return database.transaction(s -> {
            int inserted = s.update("""
                    INSERT INTO app_user (name, password, admin, all_cameras, created_at) SELECT ?, ?, ?, ?, ?
                    WHERE NOT (? AND EXISTS (SELECT 1 FROM app_user)) ON CONFLICT DO NOTHING
                    """, name, passwordHash, bit(permissions.admin()), bit(permissions.allCameras()), System.currentTimeMillis(), bit(first));
            if (inserted == 0) throw new InputException(first ? "The first account exists already." : "Another user has this name.");
            long id = s.query(rs -> rs.getLong(1), "SELECT last_insert_rowid()").getFirst();
            // Of the time before this name had a user.
            s.update("DELETE FROM login_failure WHERE name = ?", name);
            setCameras(s, id, permissions);
            return s.query(ROW, SELECT + "WHERE id = ?", id).getFirst();
        });
    }

    void setPermissions(long id, Permissions permissions) {
        database.transaction(s -> {
            s.update("UPDATE app_user SET admin = ?, all_cameras = ? WHERE id = ?", bit(permissions.admin()), bit(permissions.allCameras()), id);
            setCameras(s, id, permissions);
            requireAdmin(s);
            return null;
        });
    }

    /** Also unlocks the account. */
    void setPassword(long id, String passwordHash) {
        database.transaction(s -> {
            s.update("DELETE FROM login_failure WHERE name = (SELECT name FROM app_user WHERE id = ?)", id);
            return s.update("UPDATE app_user SET password = ? WHERE id = ?", passwordHash, id);
        });
    }

    void delete(long id) {
        database.transaction(s -> {
            s.update("DELETE FROM app_user WHERE id = ?", id);
            requireAdmin(s);
            return null;
        });
    }

    private static void setCameras(Database.Session s, long id, Permissions permissions) throws SQLException {
        s.update("DELETE FROM user_camera WHERE user_id = ?", id);
        for (String camera : permissions.list()) {
            s.update("INSERT INTO user_camera (user_id, camera_id) VALUES (?, ?)", id, camera);
        }
    }

    /** The exception cancels the transaction. */
    private static void requireAdmin(Database.Session s) throws SQLException {
        if (s.query(rs -> 1, "SELECT 1 FROM app_user WHERE admin = 1 LIMIT 1").isEmpty()) {
            throw new InputException("This is the only administrator. Make another user an administrator first.");
        }
    }

    private static int bit(boolean b) {
        return b ? 1 : 0;
    }
}
