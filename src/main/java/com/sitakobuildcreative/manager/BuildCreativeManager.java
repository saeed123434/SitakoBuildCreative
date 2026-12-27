package com.sitakobuildcreative.manager;

import com.sitakobuildcreative.SitakoBuildCreativePlugin;
import com.sitakobuildcreative.database.BuildCreativeDatabase;
import com.sitakobuildcreative.database.BuildCreativeDatabase.GrantRecord;
import com.sitakobuildcreative.database.BuildCreativeDatabase.SnapshotRecord;
import com.sitakobuildcreative.util.InventorySerializer;
import com.sitakobuildcreative.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Manages Build Creative grants, active sessions, lossless Survival/Creative inventory swapping,
 * crash-recovery restores, and 5-second fall-damage exit grace periods.
 */
public final class BuildCreativeManager {

    private static final String MODE_SURVIVAL = "SURVIVAL";
    private static final String MODE_CREATIVE = "CREATIVE";

    private final SitakoBuildCreativePlugin plugin;
    private final BuildCreativeDatabase db;

    private final Set<UUID> activeBuilders = ConcurrentHashMap.newKeySet();
    private final Set<UUID> internalModeSwitch = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> fallGraceUntilMs = new ConcurrentHashMap<>();
    private final Map<UUID, GrantRecord> grantCache = new ConcurrentHashMap<>();
    private final Map<UUID, PermissionAttachment> worldEditAttachments = new ConcurrentHashMap<>();

    private BukkitTask tickTask;

    public BuildCreativeManager(SitakoBuildCreativePlugin plugin, BuildCreativeDatabase db) {
        this.plugin = plugin;
        this.db = db;
    }

    public void start() {
        reloadGrantCache();
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickActiveBuilders, 20L, 20L);
    }

    public void stop() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        // Gracefully return every online Build Creative player to Survival before shutdown
        for (UUID uuid : List.copyOf(activeBuilders)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                exitBuildCreative(player, true);
            }
        }
        activeBuilders.clear();
        fallGraceUntilMs.clear();
    }

    public void reloadGrantCache() {
        grantCache.clear();
        long now = System.currentTimeMillis();
        for (GrantRecord rec : db.listGrants()) {
            if (rec.isExpired(now)) {
                db.revokeGrant(rec.uuid());
            } else {
                grantCache.put(rec.uuid(), rec);
            }
        }
    }

    public boolean hasAccess(Player player) {
        if (player == null) {
            return false;
        }
        if (player.hasPermission("sitakobuildcreative.use") || player.hasPermission("sitakobuildcreative.admin")) {
            return true;
        }
        GrantRecord rec = grantCache.get(player.getUniqueId());
        if (rec == null) {
            return false;
        }
        if (rec.isExpired(System.currentTimeMillis())) {
            grantCache.remove(player.getUniqueId());
            db.revokeGrant(player.getUniqueId());
            return false;
        }
        return true;
    }

    public GrantRecord getGrant(UUID uuid) {
        GrantRecord rec = grantCache.get(uuid);
        if (rec == null) {
            rec = db.getGrant(uuid);
            if (rec != null && !rec.isExpired(System.currentTimeMillis())) {
                grantCache.put(uuid, rec);
            } else if (rec != null) {
                db.revokeGrant(uuid);
                return null;
            }
        } else if (rec.isExpired(System.currentTimeMillis())) {
            grantCache.remove(uuid);
            db.revokeGrant(uuid);
            return null;
        }
        return rec;
    }

    public Collection<GrantRecord> listActiveGrants() {
        reloadGrantCache();
        return Collections.unmodifiableCollection(grantCache.values());
    }

    public void grant(UUID uuid, String playerName, String grantedBy, long durationMs, boolean worldEditEnabled) {
        long now = System.currentTimeMillis();
        long expiresAt = durationMs > 0L ? (now + durationMs) : 0L;
        GrantRecord rec = new GrantRecord(uuid, playerName, grantedBy, now, expiresAt, worldEditEnabled);
        grantCache.put(uuid, rec);
        db.saveGrant(uuid, playerName, grantedBy, now, expiresAt, worldEditEnabled);
        Player online = Bukkit.getPlayer(uuid);
        if (online != null && online.isOnline() && isInBuildCreative(uuid)) {
            syncWorldEditAttachment(online);
        }
    }

    public boolean isWorldEditEnabledGlobally() {
        return plugin.getConfig().getBoolean("worldedit.enabled", true);
    }

    public void setWorldEditEnabledGlobally(boolean enabled) {
        plugin.getConfig().set("worldedit.enabled", enabled);
        plugin.saveConfig();
        for (UUID uuid : List.copyOf(activeBuilders)) {
            Player online = Bukkit.getPlayer(uuid);
            if (online != null && online.isOnline()) {
                syncWorldEditAttachment(online);
            }
        }
    }

    public boolean hasWorldEditAccess(Player player) {
        if (player == null || !isWorldEditEnabledGlobally()) {
            return false;
        }
        if (player.hasPermission("sitakobuildcreative.worldedit") || player.hasPermission("sitakobuildcreative.bypass")) {
            return true;
        }
        GrantRecord rec = getGrant(player.getUniqueId());
        return rec != null && rec.worldEditEnabled();
    }

    public boolean setPlayerWorldEdit(UUID uuid, String playerName, boolean enabled) {
        GrantRecord existing = getGrant(uuid);
        if (existing == null) {
            return false;
        }
        GrantRecord updated = new GrantRecord(
                existing.uuid(),
                playerName != null ? playerName : existing.playerName(),
                existing.grantedBy(),
                existing.grantedAt(),
                existing.expiresAt(),
                enabled
        );
        grantCache.put(uuid, updated);
        db.setGrantWorldEdit(uuid, enabled);
        Player online = Bukkit.getPlayer(uuid);
        if (online != null && online.isOnline() && isInBuildCreative(uuid)) {
            syncWorldEditAttachment(online);
        }
        return true;
    }

    public void syncAllActiveWorldEditAttachments() {
        for (UUID uuid : List.copyOf(activeBuilders)) {
            Player online = Bukkit.getPlayer(uuid);
            if (online != null && online.isOnline()) {
                syncWorldEditAttachment(online);
            }
        }
    }

    private void syncWorldEditAttachment(Player player) {
        removeWorldEditAttachment(player);
        if (!isInBuildCreative(player.getUniqueId()) || !hasWorldEditAccess(player)) {
            player.updateCommands();
            return;
        }
        List<String> perms = plugin.getConfig().getStringList("worldedit.permissions");
        if (perms.isEmpty()) {
            player.updateCommands();
            return;
        }
        PermissionAttachment att = player.addAttachment(plugin);
        // Allow CommandWhitelist to pass WorldEdit commands while inside Build Creative (removed immediately on exit)
        att.setPermission("commandwhitelist.bypass", true);
        for (String node : perms) {
            if (node != null && !node.isBlank()) {
                att.setPermission(node.trim(), true);
            }
        }
        worldEditAttachments.put(player.getUniqueId(), att);
        player.recalculatePermissions();
        player.updateCommands();
    }

    private void removeWorldEditAttachment(Player player) {
        PermissionAttachment old = worldEditAttachments.remove(player.getUniqueId());
        if (old != null) {
            try {
                player.removeAttachment(old);
            } catch (IllegalArgumentException ignored) {
            }
            player.recalculatePermissions();
        }
    }

    public boolean revoke(UUID uuid) {
        grantCache.remove(uuid);
        boolean removed = db.revokeGrant(uuid);
        Player online = Bukkit.getPlayer(uuid);
        if (online != null && online.isOnline() && isInBuildCreative(uuid)) {
            exitBuildCreative(online, false);
            online.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + "<red>Your Build Creative access was revoked. You have been returned to Survival.</red>"));
        }
        return removed;
    }

    public boolean isInBuildCreative(UUID uuid) {
        return activeBuilders.contains(uuid);
    }

    public boolean isInternalModeSwitch(UUID uuid) {
        return internalModeSwitch.contains(uuid);
    }

    public Set<UUID> getActiveBuilderIds() {
        return Collections.unmodifiableSet(activeBuilders);
    }

    public boolean hasFallGrace(UUID uuid) {
        Long until = fallGraceUntilMs.get(uuid);
        if (until == null) {
            return false;
        }
        if (System.currentTimeMillis() <= until) {
            return true;
        }
        fallGraceUntilMs.remove(uuid);
        return false;
    }

    public boolean toggle(Player player) {
        if (isInBuildCreative(player.getUniqueId())) {
            return exitBuildCreative(player, false);
        }
        return enterBuildCreative(player);
    }

    public boolean enterBuildCreative(Player player) {
        UUID uuid = player.getUniqueId();
        if (isInBuildCreative(uuid)) {
            player.sendMessage(TextUtil.mm(plugin.getPrefix() + "<yellow>You are already in Build Creative mode.</yellow>"));
            return false;
        }
        if (!plugin.getPolicy().isWorldAllowed(player.getWorld().getName())
                && !player.hasPermission("sitakobuildcreative.bypass")) {
            player.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + "<red>✖ Build Creative is not allowed in world <white>" + TextUtil.escape(player.getWorld().getName()) + "</white>.</red>"));
            return false;
        }

        player.closeInventory();

        // 1. Save exact Survival inventory + armor + offhand + XP + health/food to SQLite BEFORE clearing
        SnapshotRecord survivalSnap = capturePlayerSnapshot(player);
        if (survivalSnap == null) {
            player.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + "<red>✖ Could not safely save your Survival inventory! Mode switch cancelled for safety.</red>"));
            return false;
        }
        db.saveSnapshot(uuid, MODE_SURVIVAL, survivalSnap);
        db.markSessionActive(uuid, player.getName());

        // 2. Clear active effects if configured
        if (plugin.getConfig().getBoolean("session.clear-effects-on-switch", true)) {
            clearPotionEffects(player);
        }

        // 3. Switch to Creative & load saved Build Creative inventory (or clean empty inventory)
        activeBuilders.add(uuid);
        setGameModeInternal(player, GameMode.CREATIVE);

        PlayerInventory inv = player.getInventory();
        inv.clear();
        inv.setArmorContents(new ItemStack[4]);
        inv.setItemInOffHand(null);

        SnapshotRecord creativeSnap = db.loadSnapshot(uuid, MODE_CREATIVE);
        if (creativeSnap != null) {
            restoreInventoryOnly(player, creativeSnap);
        }
        syncWorldEditAttachment(player);
        player.updateInventory();

        String weTag = hasWorldEditAccess(player)
                ? " <aqua>[WorldEdit: ON]</aqua>"
                : " <gray>[WorldEdit: OFF]</gray>";
        player.playSound(player.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.7f, 1.4f);
        player.sendMessage(TextUtil.mm(plugin.getPrefix()
                + "<green>✔ Switched to <bold>Build Creative</bold>!</green>" + weTag
                + " <gray>(Building only — Survival inventory safely stored. Type <yellow>/gmb</yellow> to return.)</gray>"));
        sendActionBar(player);
        return true;
    }

    public boolean exitBuildCreative(Player player, boolean silent) {
        UUID uuid = player.getUniqueId();
        boolean wasActive = activeBuilders.remove(uuid);
        if (!wasActive && !db.hasActiveSession(uuid)) {
            if (!silent) {
                player.sendMessage(TextUtil.mm(plugin.getPrefix() + "<yellow>You are already in Survival mode.</yellow>"));
            }
            return false;
        }

        player.closeInventory();

        // 1. Save current Build Creative inventory for next time
        if (wasActive) {
            SnapshotRecord creativeSnap = capturePlayerSnapshot(player);
            if (creativeSnap != null) {
                db.saveSnapshot(uuid, MODE_CREATIVE, creativeSnap);
            }
        }

        // 2. Clear all Creative items, WorldEdit permissions & effects completely
        removeWorldEditAttachment(player);
        PlayerInventory inv = player.getInventory();
        inv.clear();
        inv.setArmorContents(new ItemStack[4]);
        inv.setItemInOffHand(null);
        if (plugin.getConfig().getBoolean("session.clear-effects-on-switch", true)) {
            clearPotionEffects(player);
        }

        // 3. Switch back to Survival with brief fall-damage grace period
        int graceSec = Math.max(0, plugin.getConfig().getInt("session.exit-fall-grace-seconds", 5));
        if (graceSec > 0) {
            fallGraceUntilMs.put(uuid, System.currentTimeMillis() + (graceSec * 1000L));
            player.setFallDistance(0f);
        }
        setGameModeInternal(player, GameMode.SURVIVAL);

        // 4. Restore exact Survival snapshot
        SnapshotRecord survivalSnap = db.loadSnapshot(uuid, MODE_SURVIVAL);
        if (survivalSnap != null) {
            restoreFullSnapshot(player, survivalSnap);
        }
        db.clearSessionActive(uuid);
        player.updateInventory();
        player.updateCommands();

        if (!silent) {
            player.playSound(player.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 0.7f, 1.2f);
            player.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + "<gold>✔ Returned to <bold>Survival</bold>.</gold> <gray>Your Survival inventory and XP have been restored.</gray>"));
            player.sendActionBar(TextUtil.mm(""));
        }
        return true;
    }

    /**
     * Crash-recovery on join: if the server crashed while a player was inside Build Creative,
     * immediately return them to Survival and restore their exact Survival snapshot.
     */
    public void handleJoinCrashRecovery(Player player) {
        UUID uuid = player.getUniqueId();
        if (db.hasActiveSession(uuid) && !activeBuilders.contains(uuid)) {
            plugin.getLogger().info("Recovering interrupted Build Creative session for " + player.getName() + " -> restoring Survival snapshot.");
            exitBuildCreative(player, true);
            player.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + "<yellow>Your previous Build Creative session was safely recovered and your Survival inventory has been restored.</yellow>"));
        }
    }

    private void tickActiveBuilders() {
        long now = System.currentTimeMillis();
        for (UUID uuid : List.copyOf(activeBuilders)) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                activeBuilders.remove(uuid);
                continue;
            }
            if (!hasAccess(player)) {
                exitBuildCreative(player, false);
                player.sendMessage(TextUtil.mm(plugin.getPrefix()
                        + "<red>Your Build Creative access has expired. Returned to Survival.</red>"));
                continue;
            }
            if (!plugin.getPolicy().isWorldAllowed(player.getWorld().getName())
                    && !player.hasPermission("sitakobuildcreative.bypass")) {
                exitBuildCreative(player, false);
                player.sendMessage(TextUtil.mm(plugin.getPrefix()
                        + "<red>Build Creative is disabled in this world. Returned to Survival.</red>"));
                continue;
            }
            sendActionBar(player);
        }
        // Clean up expired fall-grace entries
        fallGraceUntilMs.entrySet().removeIf(e -> now > e.getValue());
    }

    private void sendActionBar(Player player) {
        if (!plugin.getConfig().getBoolean("actionbar.enabled", true)) {
            return;
        }
        String text = plugin.getConfig().getString("actionbar.text",
                "<gradient:#00E676:#FFD54F><bold>✦ BUILD CREATIVE ✦</bold></gradient> <gray>— Building Only |</gray> <yellow>/gmb</yellow> <gray>to return</gray>");
        player.sendActionBar(TextUtil.mm(text));
    }

    private void setGameModeInternal(Player player, GameMode mode) {
        UUID uuid = player.getUniqueId();
        internalModeSwitch.add(uuid);
        try {
            player.setGameMode(mode);
        } finally {
            internalModeSwitch.remove(uuid);
        }
    }

    private SnapshotRecord capturePlayerSnapshot(Player player) {
        try {
            PlayerInventory inv = player.getInventory();
            byte[] contents = InventorySerializer.serializeArray(inv.getStorageContents());
            byte[] armor = InventorySerializer.serializeArray(inv.getArmorContents());
            byte[] offhand = InventorySerializer.serializeSingle(inv.getItemInOffHand());
            return new SnapshotRecord(
                    contents,
                    armor,
                    offhand,
                    player.getLevel(),
                    player.getExp(),
                    player.getFoodLevel(),
                    player.getHealth()
            );
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to serialize inventory snapshot for " + player.getName(), e);
            return null;
        }
    }

    private void restoreInventoryOnly(Player player, SnapshotRecord snap) {
        try {
            PlayerInventory inv = player.getInventory();
            if (snap.contents() != null && snap.contents().length > 0) {
                inv.setStorageContents(InventorySerializer.deserializeArray(snap.contents()));
            }
            if (snap.armor() != null && snap.armor().length > 0) {
                inv.setArmorContents(InventorySerializer.deserializeArray(snap.armor()));
            }
            inv.setItemInOffHand(InventorySerializer.deserializeSingle(snap.offhand()));
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to restore inventory snapshot for " + player.getName(), e);
        }
    }

    private void restoreFullSnapshot(Player player, SnapshotRecord snap) {
        restoreInventoryOnly(player, snap);
        player.setLevel(Math.max(0, snap.expLevel()));
        player.setExp(Math.max(0f, Math.min(1f, snap.expProgress())));
        player.setFoodLevel(Math.max(0, Math.min(20, snap.foodLevel())));
        AttributeInstance maxHpAttr = player.getAttribute(Attribute.GENERIC_MAX_HEALTH);
        double maxHp = maxHpAttr != null ? maxHpAttr.getValue() : 20.0;
        double safeHp = Math.max(1.0, Math.min(maxHp, snap.health()));
        player.setHealth(safeHp);
    }

    private static void clearPotionEffects(Player player) {
        for (PotionEffect effect : List.copyOf(player.getActivePotionEffects())) {
            player.removePotionEffect(effect.getType());
        }
        player.setAbsorptionAmount(0.0);
        player.setFireTicks(0);
    }
}
