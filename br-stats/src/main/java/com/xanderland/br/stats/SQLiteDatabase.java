package com.xanderland.br.stats;

import com.xanderland.br.api.PlayerIdentity;
import com.xanderland.br.api.PlayerRecord;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Single JDBC connection with WAL mode. All access is serialized by the caller/executor. */
public final class SQLiteDatabase implements AutoCloseable {
    private final Connection connection;

    public SQLiteDatabase(String path, int busyTimeoutMs) throws SQLException, ClassNotFoundException {
        Class.forName("org.sqlite.JDBC");
        File file = new File(path);
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        this.connection = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA journal_mode=WAL");
            statement.execute("PRAGMA synchronous=NORMAL");
            statement.execute("PRAGMA foreign_keys=ON");
            statement.execute("PRAGMA busy_timeout=" + Math.max(1000, busyTimeoutMs));
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS br_players (
                        uuid TEXT PRIMARY KEY,
                        name TEXT NOT NULL,
                        hearts REAL NOT NULL DEFAULT 10,
                        kills INTEGER NOT NULL DEFAULT 0,
                        deaths INTEGER NOT NULL DEFAULT 0,
                        wins INTEGER NOT NULL DEFAULT 0,
                        matches INTEGER NOT NULL DEFAULT 0,
                        updated_at INTEGER NOT NULL
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS br_events (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        time INTEGER NOT NULL,
                        type TEXT NOT NULL,
                        uuid TEXT NOT NULL,
                        detail TEXT
                    )
                    """);
        }
        migrateIdentityType();
    }

    /**
     * Adds the identity provenance column to an existing database and backfills it from
     * the UUID itself. Original rows, hearts and keys are preserved; the caller is
     * responsible for running this against a copy and verifying integrity/rollback.
     */
    private void migrateIdentityType() throws SQLException {
        boolean present = false;
        try (ResultSet rs = connection.getMetaData().getColumns(null, null, "br_players", "identity_type")) {
            present = rs.next();
        }
        if (present) {
            return;
        }
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate(
                    "ALTER TABLE br_players ADD COLUMN identity_type TEXT NOT NULL DEFAULT 'JAVA_OFFLINE'");
        }
        for (UUID uuid : loadAll().keySet()) {
            try (PreparedStatement ps = connection.prepareStatement(
                    "UPDATE br_players SET identity_type=? WHERE uuid=?")) {
                ps.setString(1, PlayerIdentity.of(uuid).type().name());
                ps.setString(2, uuid.toString());
                ps.executeUpdate();
            }
        }
    }

    /** Identity provenance stored for a player, or null when the player has no record yet. */
    public synchronized String identityType(UUID uuid) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT identity_type FROM br_players WHERE uuid=?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    public synchronized Map<UUID, PlayerRecord> loadAll() throws SQLException {
        Map<UUID, PlayerRecord> result = new HashMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT uuid,name,hearts,kills,deaths,wins,matches FROM br_players")) {
            while (rs.next()) {
                try {
                    UUID uuid = UUID.fromString(rs.getString("uuid"));
                    result.put(uuid, new PlayerRecord(
                            uuid,
                            rs.getString("name"),
                            rs.getDouble("hearts"),
                            rs.getInt("kills"),
                            rs.getInt("deaths"),
                            rs.getInt("wins"),
                            rs.getInt("matches")));
                } catch (IllegalArgumentException ignored) {
                    // Skip malformed legacy rows instead of failing server startup.
                }
            }
        }
        return result;
    }

    public synchronized void upsert(PlayerRecord record) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO br_players (uuid,name,hearts,kills,deaths,wins,matches,updated_at,identity_type)
                VALUES (?,?,?,?,?,?,?,?,?)
                ON CONFLICT(uuid) DO UPDATE SET
                  name=excluded.name,
                  hearts=excluded.hearts,
                  kills=excluded.kills,
                  deaths=excluded.deaths,
                  wins=excluded.wins,
                  matches=excluded.matches,
                  updated_at=excluded.updated_at,
                  identity_type=excluded.identity_type
                """)) {
            ps.setString(1, record.getUuid().toString());
            ps.setString(2, record.getName());
            ps.setDouble(3, record.getHearts());
            ps.setInt(4, record.getKills());
            ps.setInt(5, record.getDeaths());
            ps.setInt(6, record.getWins());
            ps.setInt(7, record.getMatches());
            ps.setLong(8, System.currentTimeMillis());
            ps.setString(9, PlayerIdentity.of(record.getUuid()).type().name());
            ps.executeUpdate();
        }
    }

    public synchronized void logEvent(String type, UUID uuid, String detail) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO br_events (time,type,uuid,detail) VALUES (?,?,?,?)")) {
            ps.setLong(1, System.currentTimeMillis());
            ps.setString(2, type);
            ps.setString(3, uuid.toString());
            ps.setString(4, detail);
            ps.executeUpdate();
        }
    }

    @Override
    public synchronized void close() throws SQLException {
        connection.close();
    }
}
