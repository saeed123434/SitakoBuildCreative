package com.sitakobuildcreative.listener;

import com.sitakobuildcreative.SitakoBuildCreativePlugin;
import com.sitakobuildcreative.database.BuildCreativeDatabase;
import com.sitakobuildcreative.manager.BuildCreativeManager;
import com.sitakobuildcreative.policy.BuildPolicy;
import com.sitakobuildcreative.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.metadata.FixedMetadataValue;

import java.util.EnumSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Enforces strict building-only lockdown for Build Creative players:
 * - Zero-drop SQLite block ledger (breaks, explosions, pistons, falling blocks)
 * - Item blacklist + NBT/saved-hotbar sanitization (no hacked shulkers/weapons)
 * - No drops, pickups, containers, GUIs, PvP, PvE, entity/NPC interaction, projectiles, or economy commands
 * - Crash-recovery on join, forced Survival on quit, 5s fall-damage grace period on exit
 */
public final class BuildProtectionListener implements Listener {

    private static final String FALLING_CREATIVE_META = "sitakobuildcreative_falling";

    private static final Set<Material> BLOCKED_INTERACT_BLOCKS = EnumSet.of(
            Material.CHEST, Material.TRAPPED_CHEST, Material.ENDER_CHEST, Material.BARREL,
            Material.HOPPER, Material.DROPPER, Material.DISPENSER,
            Material.FURNACE, Material.BLAST_FURNACE, Material.SMOKER,
            Material.BREWING_STAND, Material.BEACON, Material.ANVIL, Material.CHIPPED_ANVIL, Material.DAMAGED_ANVIL,
            Material.ENCHANTING_TABLE, Material.GRINDSTONE, Material.SMITHING_TABLE,
            Material.CARTOGRAPHY_TABLE, Material.LOOM, Material.STONECUTTER,
            Material.LECTERN, Material.JUKEBOX, Material.DECORATED_POT, Material.CHISELED_BOOKSHELF,
            Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.COMPOSTER,
            Material.RESPAWN_ANCHOR, Material.LODESTONE, Material.COMMAND_BLOCK,
            Material.CHAIN_COMMAND_BLOCK, Material.REPEATING_COMMAND_BLOCK,
            Material.STRUCTURE_BLOCK, Material.JIGSAW, Material.SPAWNER
    );

    private final SitakoBuildCreativePlugin plugin;
    private final BuildCreativeManager manager;
    private final BuildCreativeDatabase db;
    private final Map<UUID, Long> lastDenyMsgMs = new ConcurrentHashMap<>();

    public BuildProtectionListener(SitakoBuildCreativePlugin plugin, BuildCreativeManager manager, BuildCreativeDatabase db) {
        this.plugin = plugin;
        this.manager = manager;
        this.db = db;
    }

    private boolean isRestricted(Player player) {
        return player != null
                && manager.isInBuildCreative(player.getUniqueId())
                && !player.hasPermission("sitakobuildcreative.bypass");
    }

    private void notifyDenied(Player player, String reason) {
        long now = System.currentTimeMillis();
        Long prev = lastDenyMsgMs.get(player.getUniqueId());
        if (prev != null && (now - prev) < 1200L) {
            return;
        }
        lastDenyMsgMs.put(player.getUniqueId(), now);
        player.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>✖ " + reason + "</red>"));
    }

    // -------------------------------------------------------------------------
    // 1. Creative Inventory Sanitization (Block Blacklist + Strip Saved-Hotbar NBT)
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryCreative(InventoryCreativeEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || !isRestricted(player)) {
            return;
        }
        ItemStack cursor = event.getCursor();
        if (cursor == null || cursor.getType().isAir()) {
            return;
        }
        BuildPolicy policy = plugin.getPolicy();
        if (policy.isItemBlocked(cursor.getType())) {
            event.setCancelled(true);
            event.setCursor(null);
            notifyDenied(player, "That item is blocked in Build Creative (building blocks only).");
            return;
        }

        // Strip any saved-hotbar custom NBT, enchants, lore, or container contents (e.g. stuffed chests/barrels)
        if (cursor.hasItemMeta()) {
            ItemMeta meta = cursor.getItemMeta();
            boolean hasIllegalMeta = meta.hasEnchants()
                    || meta.hasLore()
                    || meta.hasDisplayName()
                    || meta.hasAttributeModifiers()
                    || meta.hasCustomModelData()
                    || !meta.getPersistentDataContainer().isEmpty()
                    || (meta instanceof BlockStateMeta);
            if (hasIllegalMeta) {
                ItemStack clean = new ItemStack(cursor.getType(), Math.min(cursor.getAmount(), cursor.getMaxStackSize()));
                event.setCursor(clean);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player player) || !isRestricted(player)) {
            return;
        }
        InventoryType type = event.getInventory().getType();
        if (type != InventoryType.PLAYER && type != InventoryType.CREATIVE && type != InventoryType.CRAFTING) {
            event.setCancelled(true);
            notifyDenied(player, "Containers and menus are disabled in Build Creative.");
        }
    }

    // -------------------------------------------------------------------------
    // 2. Drops, Pickups, Projectiles, Combat & Entity Interactions
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (isRestricted(event.getPlayer())) {
            event.setCancelled(true);
            notifyDenied(event.getPlayer(), "You cannot drop items in Build Creative.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && isRestricted(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        Projectile proj = event.getEntity();
        if (proj.getShooter() instanceof Player player && isRestricted(player)) {
            event.setCancelled(true);
            notifyDenied(player, "Projectiles are disabled in Build Creative.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        Player attacker = null;
        if (event.getDamager() instanceof Player p) {
            attacker = p;
        } else if (event.getDamager() instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            attacker = p;
        }
        if (attacker != null && isRestricted(attacker)) {
            event.setCancelled(true);
            notifyDenied(attacker, "PvP and PvE combat are disabled in Build Creative.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (isRestricted(event.getPlayer())) {
            event.setCancelled(true);
            notifyDenied(event.getPlayer(), "Entity and NPC interactions are disabled in Build Creative.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteractAtEntity(PlayerInteractAtEntityEvent event) {
        if (isRestricted(event.getPlayer())) {
            event.setCancelled(true);
            notifyDenied(event.getPlayer(), "Entity interactions are disabled in Build Creative.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (!isRestricted(player)) {
            return;
        }
        ItemStack hand = event.getItem();
        if (hand != null && !hand.getType().isAir() && plugin.getPolicy().isItemBlocked(hand.getType())) {
            event.setCancelled(true);
            notifyDenied(player, "That item is blocked in Build Creative.");
            return;
        }
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && event.getClickedBlock() != null) {
            Block clicked = event.getClickedBlock();
            Material mat = clicked.getType();
            if (BLOCKED_INTERACT_BLOCKS.contains(mat)
                    || mat.name().endsWith("_SHULKER_BOX")
                    || mat.name().endsWith("_BED")
                    || clicked.getState() instanceof Container) {
                event.setCancelled(true);
                notifyDenied(player, "You cannot open or use containers in Build Creative.");
            }
        }
    }

    // -------------------------------------------------------------------------
    // 3. Zero-Drop Creative Block Ledger (Place, Break, Explode, Pistons, Falling)
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlaceGuard(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        if (!isRestricted(player)) {
            return;
        }
        Material placed = event.getBlockPlaced().getType();
        if (plugin.getPolicy().isItemBlocked(placed)) {
            event.setCancelled(true);
            notifyDenied(player, "You cannot place that block in Build Creative.");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlaceTrack(BlockPlaceEvent event) {
        if (!plugin.getConfig().getBoolean("block-ledger.enabled", true)) {
            return;
        }
        Player player = event.getPlayer();
        if (!manager.isInBuildCreative(player.getUniqueId())) {
            return;
        }
        Block b = event.getBlockPlaced();
        db.recordCreativeBlock(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), player.getName());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block b = event.getBlock();
        Player player = event.getPlayer();

        // Prevent breaking indestructible/bedrock blocks while in Build Creative
        if (isRestricted(player) && plugin.getPolicy().isBreakBlocked(b.getType())) {
            event.setCancelled(true);
            notifyDenied(player, "You cannot break that block in Build Creative.");
            return;
        }

        // Zero-drop enforcement for ANYONE (Survival or Creative) breaking a creative-placed block!
        if (plugin.getConfig().getBoolean("block-ledger.enabled", true)
                && db.removeCreativeBlock(b.getWorld().getName(), b.getX(), b.getY(), b.getZ())) {
            event.setDropItems(false);
            event.setExpToDrop(0);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (!plugin.getConfig().getBoolean("block-ledger.enabled", true)) {
            return;
        }
        stripCreativeBlocksFromExplosion(event.blockList().iterator());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (!plugin.getConfig().getBoolean("block-ledger.enabled", true)) {
            return;
        }
        stripCreativeBlocksFromExplosion(event.blockList().iterator());
    }

    private void stripCreativeBlocksFromExplosion(Iterator<Block> it) {
        while (it.hasNext()) {
            Block b = it.next();
            if (db.removeCreativeBlock(b.getWorld().getName(), b.getX(), b.getY(), b.getZ())) {
                b.setType(Material.AIR, false);
                it.remove();
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (!plugin.getConfig().getBoolean("block-ledger.block-pistons-on-creative-blocks", true)) {
            return;
        }
        for (Block b : event.getBlocks()) {
            if (db.isCreativeBlock(b.getWorld().getName(), b.getX(), b.getY(), b.getZ())) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (!plugin.getConfig().getBoolean("block-ledger.block-pistons-on-creative-blocks", true)) {
            return;
        }
        for (Block b : event.getBlocks()) {
            if (db.isCreativeBlock(b.getWorld().getName(), b.getX(), b.getY(), b.getZ())) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFallingBlockChange(EntityChangeBlockEvent event) {
        if (!plugin.getConfig().getBoolean("block-ledger.block-falling-drops", true)) {
            return;
        }
        Entity entity = event.getEntity();
        Block b = event.getBlock();
        if (entity instanceof FallingBlock fb) {
            if (event.getTo().isAir()) {
                // Block started falling
                if (db.removeCreativeBlock(b.getWorld().getName(), b.getX(), b.getY(), b.getZ())) {
                    fb.setDropItem(false);
                    fb.setMetadata(FALLING_CREATIVE_META, new FixedMetadataValue(plugin, true));
                }
            } else if (fb.hasMetadata(FALLING_CREATIVE_META)) {
                // Creative falling block landed -> re-record at new location
                db.recordCreativeBlock(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), "falling_creative");
            }
        }
    }

    // -------------------------------------------------------------------------
    // 4. Command Lockdown, Session Safety & Exit Fall Grace
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommandPreprocess(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        String msg = event.getMessage().trim();

        // Allow granted builders to toggle /gmb (/buildcreative, /buildmode, /bcreative) even if CommandWhitelist hasn't whitelisted it yet
        if (msg.startsWith("/")) {
            String[] parts = msg.substring(1).split("\\s+");
            if (parts.length >= 1 && parts.length <= 2) {
                String base = parts[0].toLowerCase(java.util.Locale.ROOT);
                int colon = base.lastIndexOf(':');
                if (colon >= 0) base = base.substring(colon + 1);
                if (base.equals("gmb") || base.equals("buildcreative") || base.equals("bcreative")
                        || base.equals("buildmode") || base.equals("creativebuild")) {
                    if (parts.length == 1 && manager.hasAccess(player)) {
                        event.setCancelled(true);
                        manager.toggle(player);
                        return;
                    } else if (parts.length == 2) {
                        String arg = parts[1].toLowerCase(java.util.Locale.ROOT);
                        if ((arg.equals("creative") || arg.equals("c") || arg.equals("on") || arg.equals("build"))
                                && manager.hasAccess(player)) {
                            event.setCancelled(true);
                            manager.enterBuildCreative(player);
                            return;
                        } else if ((arg.equals("survival") || arg.equals("s") || arg.equals("off") || arg.equals("exit"))
                                && (manager.hasAccess(player) || manager.isInBuildCreative(player.getUniqueId()))) {
                            event.setCancelled(true);
                            manager.exitBuildCreative(player, false);
                            return;
                        }
                    }
                }
            }
        }

        if (!isRestricted(player)) {
            return;
        }
        if (BuildPolicy.isWorldEditCommand(event.getMessage()) && !manager.hasWorldEditAccess(player)) {
            event.setCancelled(true);
            notifyDenied(player, "WorldEdit is disabled for your Build Creative access.");
            return;
        }
        if (plugin.getPolicy().isCommandBlocked(event.getMessage())) {
            event.setCancelled(true);
            notifyDenied(player, "That command is disabled in Build Creative. Use /gmb to return to Survival first.");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        lastDenyMsgMs.remove(player.getUniqueId());
        if (manager.isInBuildCreative(player.getUniqueId())
                && plugin.getConfig().getBoolean("session.force-survival-on-quit", true)) {
            manager.exitBuildCreative(player, true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                manager.handleJoinCrashRecovery(player);
            }
        }, 2L);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        if (manager.isInternalModeSwitch(uuid)) {
            return;
        }
        if (manager.isInBuildCreative(uuid) && event.getNewGameMode() != GameMode.CREATIVE) {
            // An admin or another plugin changed their gamemode out of Creative -> cleanly restore Survival snapshot!
            event.setCancelled(true);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && manager.isInBuildCreative(uuid)) {
                    manager.exitBuildCreative(player, false);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        if (isRestricted(player) && !plugin.getPolicy().isWorldAllowed(player.getWorld().getName())) {
            manager.exitBuildCreative(player, false);
            player.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + "<red>Build Creative is disabled in <white>" + TextUtil.escape(player.getWorld().getName())
                    + "</white>. You were returned to Survival.</red>"));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (manager.isInBuildCreative(player.getUniqueId())) {
            event.getDrops().clear();
            event.setDroppedExp(0);
            event.setKeepInventory(false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (manager.isInBuildCreative(player.getUniqueId())) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && manager.isInBuildCreative(player.getUniqueId())) {
                    manager.exitBuildCreative(player, false);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFallDamage(EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.FALL
                && event.getEntity() instanceof Player player
                && manager.hasFallGrace(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }
}
