package com.sitakoac.database;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * SQLite WAL database for SitakoAntiCheat violation & kick audit history.
 */
public final class AcDatabase {

    public record ViolationLogRow(
            long id, UUID uuid, String playerName, String checkName,
            double vl, double maxVl, int ping, double tps,
            boolean punished, String details, long createdAt
    ) {
    }

    private final File dbFile;
    private final Logger logger;
    private final Object lock = new Object();
    private Connection connection;

    public AcDatabase(File dbFile, Logger logger) {
        this.dbFile = dbFile;
        this.logger = logger != null ? logger : Logger.getLogger("SitakoAntiCheat");
    }

    public void init() throws SQLException {
        File parent = dbFile.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new SQLException("SQLite JDBC driver missing", e);
        }
        synchronized (lock) {
            connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL;");
                st.execute("PRAGMA synchronous=NORMAL;");
                st.execute("PRAGMA busy_timeout=5000;");
                st.execute("""
                        CREATE TABLE IF NOT EXISTS ac_violations (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            uuid TEXT NOT NULL,
                            player_name TEXT NOT NULL,
                            check_name TEXT NOT NULL,
                            vl REAL NOT NULL,
                            max_vl REAL NOT NULL,
                            ping INTEGER NOT NULL DEFAULT 0,
                            tps REAL NOT NULL DEFAULT 20.0,
                            punished INTEGER NOT NULL DEFAULT 0,
                            details TEXT NOT NULL DEFAULT '',
                            created_at INTEGER NOT NULL
                        );
                        """);
                st.execute("CREATE INDEX IF NOT EXISTS idx_ac_viol_name ON ac_violations (player_name, created_at DESC);");
                st.execute("CREATE INDEX IF NOT EXISTS idx_ac_viol_uuid ON ac_violations (uuid, created_at DESC);");
            }
        }
    }

    public void close() {
        synchronized (lock) {
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException e) {
                    logger.log(Level.WARNING, "Failed closing AcDatabase", e);
                } finally {
                    connection = null;
                }
            }
        }
    }

    public void logViolation(UUID uuid, String playerName, String checkName, double vl, double maxVl,
                             int ping, double tps, boolean punished, String details) {
        synchronized (lock) {
            if (connection == null) return;
            try (PreparedStatement ps = connection.prepareStatement("""
                    INSERT INTO ac_violations (uuid, player_name, check_name, vl, max_vl, ping, tps, punished, details, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, playerName);
                ps.setString(3, checkName);
                ps.setDouble(4, vl);
                ps.setDouble(5, maxVl);
                ps.setInt(6, ping);
                ps.setDouble(7, tps);
                ps.setInt(8, punished ? 1 : 0);
                ps.setString(9, details != null ? details : "");
                ps.setLong(10, System.currentTimeMillis());
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed logging AC violation", e);
            }
        }
    }

    public List<ViolationLogRow> queryLogs(String playerName, int page, int pageSize) {
        List<ViolationLogRow> rows = new ArrayList<>();
        int offset = Math.max(0, (Math.max(1, page) - 1) * Math.max(1, pageSize));
        synchronized (lock) {
            if (connection == null) return rows;
            try (PreparedStatement ps = connection.prepareStatement("""
                    SELECT * FROM ac_violations
                    WHERE LOWER(player_name) = LOWER(?)
                    ORDER BY created_at DESC
                    LIMIT ? OFFSET ?
                    """)) {
                ps.setString(1, playerName);
                ps.setInt(2, pageSize);
                ps.setInt(3, offset);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        rows.add(new ViolationLogRow(
                                rs.getLong("id"),
                                UUID.fromString(rs.getString("uuid")),
                                rs.getString("player_name"),
                                rs.getString("check_name"),
                                rs.getDouble("vl"),
                                rs.getDouble("max_vl"),
                                rs.getInt("ping"),
                                rs.getDouble("tps"),
                                rs.getInt("punished") != 0,
                                rs.getString("details"),
                                rs.getLong("created_at")
                        ));
                    }
                }
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed querying AC logs for " + playerName, e);
            }
        }
        return rows;
    }

    public int countKicks(UUID uuid) {
        synchronized (lock) {
            if (connection == null || uuid == null) return 0;
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT COUNT(*) FROM ac_violations WHERE uuid = ? AND punished = 1")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) return rs.getInt(1);
                }
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed counting kicks", e);
            }
        }
        return 0;
    }
}
