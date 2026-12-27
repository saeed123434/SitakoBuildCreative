package com.sitakobuildcreative;

import com.sitakobuildcreative.database.BuildCreativeDatabase;
import com.sitakobuildcreative.database.BuildCreativeDatabase.GrantRecord;
import com.sitakobuildcreative.database.BuildCreativeDatabase.SnapshotRecord;
import com.sitakobuildcreative.policy.BuildPolicy;
import com.sitakobuildcreative.util.TimeUtil;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class BuildCreativeTest {

    @Test
    void testDurationParsing() {
        assertEquals(0L, TimeUtil.parseDurationMillis("permanent"));
        assertEquals(0L, TimeUtil.parseDurationMillis("perm"));
        assertEquals(0L, TimeUtil.parseDurationMillis("0"));
        assertEquals(30 * 60_000L, TimeUtil.parseDurationMillis("30m"));
        assertEquals(12 * 3_600_000L, TimeUtil.parseDurationMillis("12h"));
        assertEquals(7 * 86_400_000L, TimeUtil.parseDurationMillis("7d"));
        assertEquals(86_400_000L + 2 * 3_600_000L, TimeUtil.parseDurationMillis("1d2h"));
        assertEquals(-1L, TimeUtil.parseDurationMillis("invalid"));
        assertEquals(-1L, TimeUtil.parseDurationMillis("-5d"));
    }

    @Test
    void testDefaultConfigPolicySecurity() throws Exception {
        try (var is = getClass().getClassLoader().getResourceAsStream("config.yml")) {
            assertNotNull(is, "config.yml resource must exist");
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(new InputStreamReader(is, StandardCharsets.UTF_8));
            BuildPolicy policy = BuildPolicy.fromConfig(cfg);

            // Dangerous / exploit items blocked
            assertTrue(policy.isItemBlocked(Material.BEDROCK));
            assertTrue(policy.isItemBlocked(Material.SPAWNER));
            assertTrue(policy.isItemBlocked(Material.TNT));
            assertTrue(policy.isItemBlocked(Material.END_CRYSTAL));
            assertTrue(policy.isItemBlocked(Material.SHULKER_BOX));
            assertTrue(policy.isItemNameBlocked("LIME_SHULKER_BOX"));
            assertTrue(policy.isItemNameBlocked("ZOMBIE_SPAWN_EGG"));
            assertTrue(policy.isItemNameBlocked("OAK_CHEST_BOAT"));
            assertTrue(policy.isItemBlocked(Material.LAVA_BUCKET));
            assertTrue(policy.isItemBlocked(Material.ELYTRA));
            assertTrue(policy.isItemBlocked(Material.ENCHANTED_BOOK));

            // Normal building blocks allowed
            assertFalse(policy.isItemBlocked(Material.OAK_PLANKS));
            assertFalse(policy.isItemBlocked(Material.STONE_BRICKS));
            assertFalse(policy.isItemBlocked(Material.QUARTZ_BLOCK));
            assertFalse(policy.isItemBlocked(Material.GLASS));
            assertFalse(policy.isItemBlocked(Material.DIAMOND_BLOCK));

            // Indestructible break blacklist
            assertTrue(policy.isBreakBlocked(Material.BEDROCK));
            assertTrue(policy.isBreakBlocked(Material.END_PORTAL_FRAME));
            assertFalse(policy.isBreakBlocked(Material.STONE));

            // Economy, storage, Slimefun, gamemode commands blocked (including namespaced!)
            assertTrue(policy.isCommandBlocked("/ah"));
            assertTrue(policy.isCommandBlocked("/shop"));
            assertTrue(policy.isCommandBlocked("/essentials:pay Ali 1000"));
            assertTrue(policy.isCommandBlocked("/trade Ali"));
            assertTrue(policy.isCommandBlocked("/ec"));
            assertTrue(policy.isCommandBlocked("/kit starter"));
            assertTrue(policy.isCommandBlocked("/sf guide"));
            assertTrue(policy.isCommandBlocked("/gmc"));

            // Toggle & safe navigation commands allowed
            assertFalse(policy.isCommandBlocked("/gmb"));
            assertFalse(policy.isCommandBlocked("/buildcreative"));
            assertFalse(policy.isCommandBlocked("/buildcreative survival"));
            assertFalse(policy.isCommandBlocked("/spawn"));
            assertFalse(policy.isCommandBlocked("/home base"));
            assertFalse(policy.isCommandBlocked("/msg Ali hi"));
            assertFalse(policy.isCommandBlocked("//wand"));

            // WorldEdit command detection
            assertTrue(BuildPolicy.isWorldEditCommand("//wand"));
            assertTrue(BuildPolicy.isWorldEditCommand("//set stone"));
            assertTrue(BuildPolicy.isWorldEditCommand("/worldedit:wand"));
            assertTrue(BuildPolicy.isWorldEditCommand("/br sphere stone 3"));
            assertFalse(BuildPolicy.isWorldEditCommand("/spawn"));
            assertFalse(BuildPolicy.isWorldEditCommand("/gmb"));

            // World checks
            assertTrue(policy.isWorldAllowed("world"));
            assertFalse(policy.isWorldAllowed("world_the_end"));
        }
    }

    @Test
    void testDatabaseGrantsSnapshotsSessionsAndCreativeBlockLedger(@TempDir Path tempDir) throws Exception {
        File dbFile = tempDir.resolve("buildcreative.db").toFile();
        BuildCreativeDatabase db = new BuildCreativeDatabase(dbFile, Logger.getLogger("Test"));
        db.init();

        UUID builderId = UUID.randomUUID();
        long now = System.currentTimeMillis();

        // 1. Permanent & timed grants + WorldEdit per-player toggle
        db.saveGrant(builderId, "BuilderAli", "saeed1234", now, 0L, false);
        GrantRecord rec = db.getGrant(builderId);
        assertNotNull(rec);
        assertEquals("BuilderAli", rec.playerName());
        assertFalse(rec.worldEditEnabled());
        assertFalse(rec.isExpired(now + 999_999_999L));

        assertTrue(db.setGrantWorldEdit(builderId, true));
        assertTrue(db.getGrant(builderId).worldEditEnabled());
        assertTrue(db.setGrantWorldEdit(builderId, false));
        assertFalse(db.getGrant(builderId).worldEditEnabled());

        // 2. Snapshots & active crash-recovery session
        SnapshotRecord snap = new SnapshotRecord(new byte[]{1, 2, 3}, new byte[]{4, 5}, new byte[]{6}, 42, 0.5f, 18, 20.0);
        db.saveSnapshot(builderId, "SURVIVAL", snap);
        db.markSessionActive(builderId, "BuilderAli");
        assertTrue(db.hasActiveSession(builderId));

        // 3. Creative block ledger
        db.recordCreativeBlock("world", 100, 64, -200, "BuilderAli");
        assertTrue(db.isCreativeBlock("world", 100, 64, -200));
        assertFalse(db.isCreativeBlock("world", 101, 64, -200));
        assertEquals(1, db.countCreativeBlocksByPlayer("BuilderAli"));
        db.close();

        // 4. Re-open DB (simulates server restart / crash recovery)
        BuildCreativeDatabase db2 = new BuildCreativeDatabase(dbFile, Logger.getLogger("Test2"));
        db2.init();
        assertTrue(db2.hasActiveSession(builderId), "Active session must survive server crash/restart");
        SnapshotRecord loaded = db2.loadSnapshot(builderId, "SURVIVAL");
        assertNotNull(loaded);
        assertEquals(42, loaded.expLevel());
        assertArrayEquals(new byte[]{1, 2, 3}, loaded.contents());
        assertTrue(db2.isCreativeBlock("world", 100, 64, -200), "Creative block cache must warm on startup");
        assertTrue(db2.removeCreativeBlock("world", 100, 64, -200));
        assertFalse(db2.isCreativeBlock("world", 100, 64, -200));

        db2.clearSessionActive(builderId);
        assertFalse(db2.hasActiveSession(builderId));
        assertTrue(db2.revokeGrant(builderId));
        assertNull(db2.getGrant(builderId));
        db2.close();
    }
}
