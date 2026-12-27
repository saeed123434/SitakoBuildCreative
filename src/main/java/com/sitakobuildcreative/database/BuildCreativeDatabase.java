package com.sitakobuildcreative.database;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * SQLite WAL persistence for SitakoBuildCreative:
 * - builder_grants: permanent or timed Build Creative access
 * - player_snapshots: crash-safe serialized SURVIVAL & CREATIVE inventories/armor/offhand/XP
 * - active_sessions: tracks players currently inside Build Creative for crash recovery on next join
 * - creative_blocks: chunk-indexed ledger of every block placed in Build Creative (for zero-drop enforcement)
 */
public final class BuildCreativeDatabase {

    public record GrantRecord(UUID uuid, String playerName, String grantedBy, long grantedAt, long expiresAt, boolean worldEditEnabled) {
        public boolean isExpired(long nowMs) {
            return expiresAt > 0L && nowMs >= expiresAt;
        }
    }

    public record SnapshotRecord(
            byte[] contents,
            byte[] armor,
            byte[] offhand,
            int expLevel,
            float expProgress,
            int foodLevel,
            double health
    ) {}

    private final File dbFile;
    private final Logger logger;
    private final Object lock = new Object();
    private final Set<String> creativeBlockCache = ConcurrentHashMap.newKeySet();
    private Connection connection;

    public BuildCreativeDatabase(File dbFile, Logger logger) {
        this.dbFile = dbFile;
        this.logger = logger != null ? logger : Logger.getLogger("SitakoBuildCreative");
    }

    public void init() throws SQLException {
        File parent = dbFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new SQLException("SQLite JDBC driver not found", e);
        }

        synchronized (lock) {
            connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL;");
                st.execute("PRAGMA synchronous=NORMAL;");
                st.execute("PRAGMA busy_timeout=5000;");

                st.execute("""
                        CREATE TABLE IF NOT EXISTS builder_grants (
                            uuid TEXT PRIMARY KEY,
                            player_name TEXT NOT NULL,
                            granted_by TEXT NOT NULL,
                            granted_at INTEGER NOT NULL,
                            expires_at INTEGER NOT NULL DEFAULT 0,
                            worldedit_enabled INTEGER NOT NULL DEFAULT 0
                        );
                        """);
                // Live migration for existing databases created before worldedit_enabled existed
                try {
                    st.execute("ALTER TABLE builder_grants ADD COLUMN worldedit_enabled INTEGER NOT NULL DEFAULT 0;");
                } catch (SQLException ignored) {
                    // Column already exists
                }

                st.execute("""
                        CREATE TABLE IF NOT EXISTS player_snapshots (
                            uuid TEXT NOT NULL,
                            mode TEXT NOT NULL,
                            contents BLOB,
                            armor BLOB,
                            offhand BLOB,
                            exp_level INTEGER NOT NULL DEFAULT 0,
                            exp_progress REAL NOT NULL DEFAULT 0,
                            food_level INTEGER NOT NULL DEFAULT 20,
                            health REAL NOT NULL DEFAULT 20.0,
                            updated_at INTEGER NOT NULL,
                            PRIMARY KEY (uuid, mode)
                        );
                        """);

                st.execute("""
                        CREATE TABLE IF NOT EXISTS active_sessions (
                            uuid TEXT PRIMARY KEY,
                            player_name TEXT NOT NULL,
                            entered_at INTEGER NOT NULL
                        );
                        """);

                st.execute("""
                        CREATE TABLE IF NOT EXISTS creative_blocks (
                            world TEXT NOT NULL,
                            x INTEGER NOT NULL,
                            y INTEGER NOT NULL,
                            z INTEGER NOT NULL,
                            chunk_x INTEGER NOT NULL,
                            chunk_z INTEGER NOT NULL,
                            placed_by TEXT NOT NULL,
                            placed_at INTEGER NOT NULL,
                            PRIMARY KEY (world, x, y, z)
                        );
                        """);

                st.execute("CREATE INDEX IF NOT EXISTS idx_creative_blocks_chunk ON creative_blocks(world, chunk_x, chunk_z);");
            }
            loadCreativeBlockCache();
        }
    }

    private void loadCreativeBlockCache() {
        creativeBlockCache.clear();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT world, x, y, z FROM creative_blocks")) {
            while (rs.next()) {
                creativeBlockCache.add(blockKey(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)));
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed to warm creative_blocks cache", e);
        }
    }

    public void close() {
        synchronized (lock) {
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException ignored) {
                }
                connection = null;
            }
        }
    }

    // -------------------------------------------------------------------------
    // Builder Grants
    // -------------------------------------------------------------------------

    public void saveGrant(UUID uuid, String playerName, String grantedBy, long grantedAt, long expiresAt, boolean worldEditEnabled) {
        synchronized (lock) {
            String sql = """
                    INSERT INTO builder_grants (uuid, player_name, granted_by, granted_at, expires_at, worldedit_enabled)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT(uuid) DO UPDATE SET
                        player_name = excluded.player_name,
                        granted_by = excluded.granted_by,
                        granted_at = excluded.granted_at,
                        expires_at = excluded.expires_at,
                        worldedit_enabled = excluded.worldedit_enabled
                    """;
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, playerName);
                ps.setString(3, grantedBy);
                ps.setLong(4, grantedAt);
                ps.setLong(5, expiresAt);
                ps.setInt(6, worldEditEnabled ? 1 : 0);
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "Failed to save builder grant for " + playerName, e);
            }
        }
    }

    public boolean setGrantWorldEdit(UUID uuid, boolean enabled) {
        synchronized (lock) {
            try (PreparedStatement ps = connection.prepareStatement(
                    "UPDATE builder_grants SET worldedit_enabled = ? WHERE uuid = ?")) {
                ps.setInt(1, enabled ? 1 : 0);
                ps.setString(2, uuid.toString());
                return ps.executeUpdate() > 0;
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "Failed to update WorldEdit flag for " + uuid, e);
                return false;
            }
        }
    }

    public boolean revokeGrant(UUID uuid) {
        synchronized (lock) {
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM builder_grants WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                return ps.executeUpdate() > 0;
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "Failed to revoke builder grant for " + uuid, e);
                return false;
            }
        }
    }

    public GrantRecord getGrant(UUID uuid) {
        synchronized (lock) {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT uuid, player_name, granted_by, granted_at, expires_at, worldedit_enabled FROM builder_grants WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return new GrantRecord(
                                UUID.fromString(rs.getString(1)),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getLong(4),
                                rs.getLong(5),
                                rs.getInt(6) != 0
                        );
                    }
                }
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to load grant for " + uuid, e);
            }
            return null;
        }
    }

    public List<GrantRecord> listGrants() {
        List<GrantRecord> out = new ArrayList<>();
        synchronized (lock) {
            try (Statement st = connection.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT uuid, player_name, granted_by, granted_at, expires_at, worldedit_enabled FROM builder_grants ORDER BY player_name COLLATE NOCASE")) {
                while (rs.next()) {
                    out.add(new GrantRecord(
                            UUID.fromString(rs.getString(1)),
                            rs.getString(2),
                            rs.getString(3),
                            rs.getLong(4),
                            rs.getLong(5),
                            rs.getInt(6) != 0
                    ));
                }
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to list builder grants", e);
            }
        }
        return out;
    }

    // -------------------------------------------------------------------------
    // Snapshots & Crash-Recovery Sessions
    // -------------------------------------------------------------------------

    public void saveSnapshot(UUID uuid, String mode, SnapshotRecord snap) {
        synchronized (lock) {
            String sql = """
                    INSERT INTO player_snapshots (uuid, mode, contents, armor, offhand, exp_level, exp_progress, food_level, health, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(uuid, mode) DO UPDATE SET
                        contents = excluded.contents,
                        armor = excluded.armor,
                        offhand = excluded.offhand,
                        exp_level = excluded.exp_level,
                        exp_progress = excluded.exp_progress,
                        food_level = excluded.food_level,
                        health = excluded.health,
                        updated_at = excluded.updated_at
                    """;
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, mode);
                ps.setBytes(3, snap.contents());
                ps.setBytes(4, snap.armor());
                ps.setBytes(5, snap.offhand());
                ps.setInt(6, snap.expLevel());
                ps.setFloat(7, snap.expProgress());
                ps.setInt(8, snap.foodLevel());
                ps.setDouble(9, snap.health());
                ps.setLong(10, System.currentTimeMillis());
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "Failed to save " + mode + " snapshot for " + uuid, e);
            }
        }
    }

    public SnapshotRecord loadSnapshot(UUID uuid, String mode) {
        synchronized (lock) {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT contents, armor, offhand, exp_level, exp_progress, food_level, health FROM player_snapshots WHERE uuid = ? AND mode = ?")) {
                ps.setString(1, uuid.toString());
                ps.setString(2, mode);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return new SnapshotRecord(
                                rs.getBytes(1),
                                rs.getBytes(2),
                                rs.getBytes(3),
                                rs.getInt(4),
                                rs.getFloat(5),
                                rs.getInt(6),
                                rs.getDouble(7)
                        );
                    }
                }
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "Failed to load " + mode + " snapshot for " + uuid, e);
            }
            return null;
        }
    }

    public void markSessionActive(UUID uuid, String playerName) {
        synchronized (lock) {
            String sql = """
                    INSERT INTO active_sessions (uuid, player_name, entered_at)
                    VALUES (?, ?, ?)
                    ON CONFLICT(uuid) DO UPDATE SET player_name = excluded.player_name, entered_at = excluded.entered_at
                    """;
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, playerName);
                ps.setLong(3, System.currentTimeMillis());
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "Failed to mark active session for " + uuid, e);
            }
        }
    }

    public void clearSessionActive(UUID uuid) {
        synchronized (lock) {
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM active_sessions WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to clear active session for " + uuid, e);
            }
        }
    }

    public boolean hasActiveSession(UUID uuid) {
        synchronized (lock) {
            try (PreparedStatement ps = connection.prepareStatement("SELECT 1 FROM active_sessions WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next();
                }
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to check active session for " + uuid, e);
                return false;
            }
        }
    }

    // -------------------------------------------------------------------------
    // Zero-Drop Creative Block Ledger
    // -------------------------------------------------------------------------

    public static String blockKey(String world, int x, int y, int z) {
        return world + ":" + x + ":" + y + ":" + z;
    }

    public void recordCreativeBlock(String world, int x, int y, int z, String placedBy) {
        creativeBlockCache.add(blockKey(world, x, y, z));
        synchronized (lock) {
            String sql = """
                    INSERT INTO creative_blocks (world, x, y, z, chunk_x, chunk_z, placed_by, placed_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(world, x, y, z) DO UPDATE SET placed_by = excluded.placed_by, placed_at = excluded.placed_at
                    """;
            try (PreparedStatement ps = connection.prepareStatement(sql)) {
                ps.setString(1, world);
                ps.setInt(2, x);
                ps.setInt(3, y);
                ps.setInt(4, z);
                ps.setInt(5, x >> 4);
                ps.setInt(6, z >> 4);
                ps.setString(7, placedBy);
                ps.setLong(8, System.currentTimeMillis());
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to record creative block at " + world + " " + x + "," + y + "," + z, e);
            }
        }
    }

    public boolean isCreativeBlock(String world, int x, int y, int z) {
        return creativeBlockCache.contains(blockKey(world, x, y, z));
    }

    public boolean removeCreativeBlock(String world, int x, int y, int z) {
        boolean existed = creativeBlockCache.remove(blockKey(world, x, y, z));
        if (!existed) {
            return false;
        }
        synchronized (lock) {
            try (PreparedStatement ps = connection.prepareStatement(
                    "DELETE FROM creative_blocks WHERE world = ? AND x = ? AND y = ? AND z = ?")) {
                ps.setString(1, world);
                ps.setInt(2, x);
                ps.setInt(3, y);
                ps.setInt(4, z);
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to remove creative block at " + world + " " + x + "," + y + "," + z, e);
            }
        }
        return true;
    }

    public int countCreativeBlocksByPlayer(String playerName) {
        synchronized (lock) {
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT COUNT(*) FROM creative_blocks WHERE LOWER(placed_by) = LOWER(?)")) {
                ps.setString(1, playerName);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            } catch (SQLException e) {
                return 0;
            }
        }
    }

    public int getTotalTrackedCreativeBlocks() {
        return creativeBlockCache.size();
    }
}
