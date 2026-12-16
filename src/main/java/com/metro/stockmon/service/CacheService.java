package com.metro.stockmon.service;

import com.metro.stockmon.model.UserStockState;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class CacheService {

    @Value("${app.data-dir:./data}")
    private String dataDir;

    private final Map<String, UserStockState> userStates = new ConcurrentHashMap<>();

    public UserStockState getState(String username) {
        return userStates.computeIfAbsent(username.toLowerCase(), u -> {
            UserStockState st = new UserStockState();
            loadCache(u, st);
            return st;
        });
    }

    private Path dbPath(String username) {
        String safe = username.replaceAll("[^a-zA-Z0-9_-]", "_").toLowerCase();
        return Path.of(dataDir).resolve("stock_cache_" + safe + ".db");
    }

    public synchronized void saveCache(String username, UserStockState st) {
        try {
            Files.createDirectories(Path.of(dataDir));
            Path p = dbPath(username);
            try (Connection con = DriverManager.getConnection("jdbc:sqlite:" + p.toAbsolutePath())) {
                con.setAutoCommit(false);
                writeTable(con, "movement", st.mv);
                writeTable(con, "doctrx", st.dt);
                writeTable(con, "lastrecv", st.lr);
                writeTable(con, "polt", st.pol);
                writeTable(con, "meta", st.meta == null || st.meta.isEmpty() ? null : List.of(st.meta));
                con.commit();
            }
        } catch (Exception e) {
            throw new RuntimeException("Gagal menyimpan cache SQLite untuk " + username + ": " + e.getMessage(), e);
        }
    }

    public synchronized void loadCache(String username, UserStockState st) {
        Path p = dbPath(username);
        if (!Files.exists(p)) return;
        try (Connection con = DriverManager.getConnection("jdbc:sqlite:" + p.toAbsolutePath())) {
            Set<String> tables = new HashSet<>();
            try (ResultSet rs = con.createStatement().executeQuery("SELECT name FROM sqlite_master WHERE type='table'")) {
                while (rs.next()) tables.add(rs.getString(1));
            }
            if (tables.contains("movement")) st.mv = readTable(con, "movement");
            if (tables.contains("doctrx")) st.dt = readTable(con, "doctrx");
            if (tables.contains("lastrecv")) st.lr = readTable(con, "lastrecv");
            if (tables.contains("polt")) st.pol = readTable(con, "polt");
            if (tables.contains("meta")) {
                List<Map<String, Object>> m = readTable(con, "meta");
                if (!m.isEmpty()) st.meta = new LinkedHashMap<>(m.get(0));
            }
        } catch (Exception e) {
            st.msg = "Gagal memuat cache: " + e.getMessage();
        }
    }

    private void writeTable(Connection con, String table, List<Map<String, Object>> rows) throws SQLException {
        try (Statement st = con.createStatement()) {
            st.execute("DROP TABLE IF EXISTS " + table);
        }
        if (rows == null || rows.isEmpty()) return;

        List<String> cols = new ArrayList<>(rows.get(0).keySet());
        StringBuilder ddl = new StringBuilder("CREATE TABLE ").append(table).append(" (");
        for (int i = 0; i < cols.size(); i++) {
            if (i > 0) ddl.append(", ");
            ddl.append("\"").append(cols.get(i)).append("\" TEXT");
        }
        ddl.append(")");
        try (Statement st = con.createStatement()) {
            st.execute(ddl.toString());
        }

        StringBuilder ins = new StringBuilder("INSERT INTO ").append(table).append(" VALUES (");
        for (int i = 0; i < cols.size(); i++) {
            if (i > 0) ins.append(", ");
            ins.append("?");
        }
        ins.append(")");
        try (PreparedStatement ps = con.prepareStatement(ins.toString())) {
            for (Map<String, Object> row : rows) {
                for (int i = 0; i < cols.size(); i++) {
                    Object v = row.get(cols.get(i));
                    ps.setString(i + 1, v == null ? null : String.valueOf(v));
                }
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private List<Map<String, Object>> readTable(Connection con, String table) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Statement st = con.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM " + table)) {
            ResultSetMetaData md = rs.getMetaData();
            int n = md.getColumnCount();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= n; i++) {
                    row.put(md.getColumnName(i), rs.getString(i));
                }
                list.add(row);
            }
        }
        return list;
    }
}
