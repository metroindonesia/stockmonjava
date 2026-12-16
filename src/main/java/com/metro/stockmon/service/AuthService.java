package com.metro.stockmon.service;

import com.metro.stockmon.model.UserAccount;
import com.metro.stockmon.model.UserRole;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AuthService {

    public static final String SESSION_COOKIE = "msm_sess";
    private static final int MAX_ATTEMPTS = 5;
    private static final long LOCKOUT_SECONDS = 60;

    @Value("${app.data-dir:./data}")
    private String dataDir;

    @Value("${app.session-idle-min:120}")
    private long sessionIdleMin;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final Map<String, UserSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, LoginAttempt> attempts = new ConcurrentHashMap<>();
    private Path authDbPath;

    public static class UserSession {
        public final String token;
        public final String username;
        public final UserRole role;
        public volatile long lastActiveEpochSec;

        public UserSession(String token, String username, UserRole role) {
            this.token = token;
            this.username = username;
            this.role = role;
            this.lastActiveEpochSec = Instant.now().getEpochSecond();
        }
    }

    private static class LoginAttempt {
        int count = 0;
        long lockedUntilEpochSec = 0;
    }

    @PostConstruct
    public void init() throws Exception {
        Path dir = Path.of(dataDir);
        Files.createDirectories(dir);
        authDbPath = dir.resolve("auth.db");
        try (Connection con = openAuthDb(); Statement st = con.createStatement()) {
            st.execute("""
                CREATE TABLE IF NOT EXISTS users (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    username TEXT NOT NULL UNIQUE,
                    password_hash TEXT NOT NULL,
                    role TEXT NOT NULL,
                    active INTEGER NOT NULL DEFAULT 1,
                    created_at TEXT NOT NULL
                )
                """);
        }
        seedDefaultAdmin();
    }

    private Connection openAuthDb() throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + authDbPath.toAbsolutePath());
    }

    private void seedDefaultAdmin() throws SQLException {
        try (Connection con = openAuthDb();
             PreparedStatement ps = con.prepareStatement("SELECT COUNT(*) FROM users WHERE username = ?")) {
            ps.setString(1, "admin");
            ResultSet rs = ps.executeQuery();
            if (rs.next() && rs.getInt(1) == 0) {
                try (PreparedStatement ins = con.prepareStatement(
                        "INSERT INTO users(username, password_hash, role, active, created_at) VALUES(?,?,?,?,?)")) {
                    ins.setString(1, "admin");
                    ins.setString(2, encoder.encode("admin123"));
                    ins.setString(3, UserRole.Admin.name());
                    ins.setInt(4, 1);
                    ins.setString(5, Instant.now().toString());
                    ins.executeUpdate();
                }
            }
        }
    }

    public UserSession login(String username, String password) {
        String key = username == null ? "" : username.trim().toLowerCase();
        long now = Instant.now().getEpochSecond();
        LoginAttempt att = attempts.computeIfAbsent(key, k -> new LoginAttempt());
        if (att.lockedUntilEpochSec > now) {
            long wait = att.lockedUntilEpochSec - now;
            throw new IllegalStateException("Terlalu banyak percobaan gagal. Coba lagi dalam " + wait + " detik.");
        }

        if (key.isEmpty() || password == null || password.isEmpty()) {
            throw new IllegalArgumentException("Username dan password wajib diisi.");
        }

        try (Connection con = openAuthDb();
             PreparedStatement ps = con.prepareStatement(
                     "SELECT username, password_hash, role, active FROM users WHERE lower(username) = ?")) {
            ps.setString(1, key);
            ResultSet rs = ps.executeQuery();
            if (!rs.next() || rs.getInt("active") != 1 || !encoder.matches(password, rs.getString("password_hash"))) {
                att.count++;
                if (att.count >= MAX_ATTEMPTS) {
                    att.lockedUntilEpochSec = now + LOCKOUT_SECONDS;
                    att.count = 0;
                    throw new IllegalStateException("5x salah password. Login dikunci 60 detik.");
                }
                throw new IllegalArgumentException("Username atau password salah.");
            }
            attempts.remove(key);
            String token = UUID.randomUUID().toString().replace("-", "");
            UserSession sess = new UserSession(token, rs.getString("username"), UserRole.fromString(rs.getString("role")));
            sessions.put(token, sess);
            return sess;
        } catch (SQLException e) {
            throw new RuntimeException("Database auth error: " + e.getMessage(), e);
        }
    }

    public UserSession getSession(String token) {
        if (token == null || token.isBlank()) return null;
        UserSession sess = sessions.get(token);
        if (sess == null) return null;
        long now = Instant.now().getEpochSecond();
        if (now - sess.lastActiveEpochSec > sessionIdleMin * 60) {
            sessions.remove(token);
            return null;
        }
        sess.lastActiveEpochSec = now;
        return sess;
    }

    public void logout(String token) {
        if (token != null) sessions.remove(token);
    }

    public List<UserAccount> listUsers() {
        List<UserAccount> list = new ArrayList<>();
        try (Connection con = openAuthDb();
             Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, username, role, active, created_at FROM users ORDER BY id")) {
            while (rs.next()) {
                list.add(new UserAccount(
                        rs.getLong("id"),
                        rs.getString("username"),
                        UserRole.fromString(rs.getString("role")),
                        rs.getInt("active") == 1,
                        rs.getString("created_at")
                ));
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
        return list;
    }

    public UserAccount createUser(String username, String password, UserRole role) {
        String u = username == null ? "" : username.trim();
        if (u.isEmpty() || password == null || password.length() < 4) {
            throw new IllegalArgumentException("Username wajib diisi dan password minimal 4 karakter.");
        }
        try (Connection con = openAuthDb();
             PreparedStatement ins = con.prepareStatement(
                     "INSERT INTO users(username, password_hash, role, active, created_at) VALUES(?,?,?,?,?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            String now = Instant.now().toString();
            ins.setString(1, u);
            ins.setString(2, encoder.encode(password));
            ins.setString(3, role.name());
            ins.setInt(4, 1);
            ins.setString(5, now);
            ins.executeUpdate();
            ResultSet keys = ins.getGeneratedKeys();
            long id = keys.next() ? keys.getLong(1) : 0;
            return new UserAccount(id, u, role, true, now);
        } catch (SQLException e) {
            if (e.getMessage() != null && e.getMessage().contains("UNIQUE")) {
                throw new IllegalArgumentException("Username '" + u + "' sudah terdaftar.");
            }
            throw new RuntimeException(e);
        }
    }

    public void updateUser(long id, UserRole role, Boolean active, String newPassword) {
        try (Connection con = openAuthDb()) {
            if (role != null) {
                try (PreparedStatement ps = con.prepareStatement("UPDATE users SET role = ? WHERE id = ?")) {
                    ps.setString(1, role.name());
                    ps.setLong(2, id);
                    ps.executeUpdate();
                }
            }
            if (active != null) {
                try (PreparedStatement ps = con.prepareStatement("UPDATE users SET active = ? WHERE id = ?")) {
                    ps.setInt(1, active ? 1 : 0);
                    ps.setLong(2, id);
                    ps.executeUpdate();
                }
            }
            if (newPassword != null && !newPassword.isBlank()) {
                if (newPassword.length() < 4) {
                    throw new IllegalArgumentException("Password minimal 4 karakter.");
                }
                try (PreparedStatement ps = con.prepareStatement("UPDATE users SET password_hash = ? WHERE id = ?")) {
                    ps.setString(1, encoder.encode(newPassword));
                    ps.setLong(2, id);
                    ps.executeUpdate();
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public void deleteUser(long id, String currentUsername) {
        try (Connection con = openAuthDb();
             PreparedStatement ps = con.prepareStatement("SELECT username FROM users WHERE id = ?")) {
            ps.setLong(1, id);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                String target = rs.getString("username");
                if (target.equalsIgnoreCase(currentUsername)) {
                    throw new IllegalArgumentException("Tidak dapat menghapus user yang sedang login.");
                }
                if (target.equalsIgnoreCase("admin")) {
                    throw new IllegalArgumentException("User default 'admin' tidak dapat dihapus.");
                }
            }
            try (PreparedStatement del = con.prepareStatement("DELETE FROM users WHERE id = ?")) {
                del.setLong(1, id);
                del.executeUpdate();
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public void changePassword(String username, String oldPassword, String newPassword) {
        if (newPassword == null || newPassword.length() < 4) {
            throw new IllegalArgumentException("Password baru minimal 4 karakter.");
        }
        try (Connection con = openAuthDb();
             PreparedStatement ps = con.prepareStatement("SELECT password_hash FROM users WHERE lower(username) = ?")) {
            ps.setString(1, username.toLowerCase());
            ResultSet rs = ps.executeQuery();
            if (!rs.next() || !encoder.matches(oldPassword == null ? "" : oldPassword, rs.getString("password_hash"))) {
                throw new IllegalArgumentException("Password lama salah.");
            }
            try (PreparedStatement upd = con.prepareStatement("UPDATE users SET password_hash = ? WHERE lower(username) = ?")) {
                upd.setString(1, encoder.encode(newPassword));
                upd.setString(2, username.toLowerCase());
                upd.executeUpdate();
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }
}
