package com.metro.stockmon.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

@Component
public class InformixConnectionManager {

    @Value("${informix.host}")
    private String host;

    @Value("${informix.port}")
    private int port;

    @Value("${informix.protocol:onsoctcp}")
    private String protocol;

    @Value("${informix.db}")
    private String db;

    @Value("${informix.server:}")
    private String server;

    @Value("${informix.user}")
    private String user;

    @Value("${informix.password}")
    private String password;

    @Value("${informix.isolation:DIRTY READ}")
    private String isolation;

    @Value("${informix.lock-wait:30}")
    private int lockWait;

    static {
        try {
            Class.forName("com.informix.jdbc.IfxDriver");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("Informix JDBC Driver (com.informix.jdbc.IfxDriver) not found", e);
        }
    }

    public String buildJdbcUrl() {
        StringBuilder sb = new StringBuilder();
        sb.append("jdbc:informix-sqli://")
          .append(host).append(":").append(port)
          .append("/").append(db)
          .append(":PROTOCOL=").append(protocol);
        if (server != null && !server.isBlank()) {
            sb.append(";INFORMIXSERVER=").append(server.trim());
        }
        return sb.toString();
    }

    /**
     * Opens a read-only Informix JDBC connection with DIRTY READ isolation and LOCK MODE WAIT.
     */
    public Connection getConnection() throws SQLException {
        Connection conn = DriverManager.getConnection(buildJdbcUrl(), user, password);
        conn.setReadOnly(true);
        try (Statement st = conn.createStatement()) {
            st.execute("SET ISOLATION TO " + isolation);
            st.execute("SET LOCK MODE TO WAIT " + lockWait);
        }
        return conn;
    }

    public boolean testConnection() throws SQLException {
        try (Connection conn = getConnection();
             Statement st = conn.createStatement()) {
            return st.executeQuery("SELECT FIRST 1 tabid FROM systables").next();
        }
    }
}
