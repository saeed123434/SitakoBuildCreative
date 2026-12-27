package com.sitakobuildcreative.command;

import com.sitakobuildcreative.SitakoBuildCreativePlugin;
import com.sitakobuildcreative.database.BuildCreativeDatabase.GrantRecord;
import com.sitakobuildcreative.manager.BuildCreativeManager;
import com.sitakobuildcreative.util.TextUtil;
import com.sitakobuildcreative.util.TimeUtil;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Unified command handler for /buildcreative (/gmb, /buildmode, /bcreative):
 * - Players with grant or sitakobuildcreative.use: toggle Survival <-> Build Creative
 * - Admins (sitakobuildcreative.admin): grant, revoke, forcesurvival, list, info, reload
 */
public final class BuildCreativeCommand implements CommandExecutor, TabCompleter {

    private final SitakoBuildCreativePlugin plugin;
    private final BuildCreativeManager manager;

    public BuildCreativeCommand(SitakoBuildCreativePlugin plugin, BuildCreativeManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // No arguments -> player self-toggle Survival <-> Build Creative
        if (args.length == 0) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>Console usage: /" + label + " <grant|revoke|forcesurvival|list|info|reload></red>"));
                return true;
            }
            if (!manager.hasAccess(player)) {
                player.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>✖ You do not have Build Creative access.</red>"));
                return true;
            }
            manager.toggle(player);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "creative", "c", "on", "build" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>Only players can enter Build Creative.</red>"));
                    return true;
                }
                if (!manager.hasAccess(player)) {
                    player.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>✖ You do not have Build Creative access.</red>"));
                    return true;
                }
                manager.enterBuildCreative(player);
                return true;
            }
            case "survival", "s", "off", "exit" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>Only players can toggle Build Creative.</red>"));
                    return true;
                }
                manager.exitBuildCreative(player, false);
                return true;
            }
            case "grant", "give", "add" -> {
                if (!requireAdmin(sender)) return true;
                handleGrant(sender, label, args);
                return true;
            }
            case "we", "worldedit" -> {
                if (!requireAdmin(sender)) return true;
                handleWorldEdit(sender, label, args);
                return true;
            }
            case "revoke", "remove", "take" -> {
                if (!requireAdmin(sender)) return true;
                handleRevoke(sender, label, args);
                return true;
            }
            case "forcesurvival", "forceexit", "kick" -> {
                if (!requireAdmin(sender)) return true;
                handleForceSurvival(sender, label, args);
                return true;
            }
            case "list" -> {
                if (!requireAdmin(sender)) return true;
                handleList(sender);
                return true;
            }
            case "info", "check" -> {
                if (!requireAdmin(sender)) return true;
                handleInfo(sender, label, args);
                return true;
            }
            case "reload" -> {
                if (!requireAdmin(sender)) return true;
                plugin.reloadAll();
                sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<green>✔ SitakoBuildCreative config reloaded.</green>"));
                return true;
            }
            default -> {
                sendUsage(sender, label);
                return true;
            }
        }
    }

    private void handleGrant(CommandSender sender, String label, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<yellow>Usage: /" + label + " grant <player> [duration|permanent] [we:on|we:off]</yellow>"));
            return;
        }
        OfflinePlayer target = resolvePlayer(args[1]);
        if (target == null || target.getUniqueId() == null) {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>✖ Player not found: <white>" + TextUtil.escape(args[1]) + "</white></red>"));
            return;
        }
        long durationMs = 0L;
        boolean weEnabled = plugin.getConfig().getBoolean("worldedit.default-on-grant", false);
        for (int i = 2; i < args.length; i++) {
            String token = args[i].toLowerCase(Locale.ROOT);
            if (token.equals("we:on") || token.equals("we=on") || token.equals("worldedit")) {
                weEnabled = true;
            } else if (token.equals("we:off") || token.equals("we=off") || token.equals("nowe")) {
                weEnabled = false;
            } else {
                long parsed = TimeUtil.parseDurationMillis(args[i]);
                if (parsed < 0L) {
                    sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>✖ Invalid argument <white>" + TextUtil.escape(args[i])
                            + "</white>. Use duration (30m, 12h, 7d, permanent) or we:on / we:off.</red>"));
                    return;
                }
                durationMs = parsed;
            }
        }
        String targetName = target.getName() != null ? target.getName() : args[1];
        manager.grant(target.getUniqueId(), targetName, sender.getName(), durationMs, weEnabled);
        String durLabel = durationMs > 0L ? TimeUtil.formatRemaining(System.currentTimeMillis() + durationMs) : "Permanent";
        String weLabel = weEnabled ? "<aqua>WorldEdit: ON</aqua>" : "<gray>WorldEdit: OFF</gray>";

        sender.sendMessage(TextUtil.mm(plugin.getPrefix()
                + "<green>✔ Granted Build Creative to <white>" + TextUtil.escape(targetName)
                + "</white> (<yellow>" + durLabel + "</yellow> | " + weLabel + ").</green>"));

        Player online = target.getPlayer();
        if (online != null && online.isOnline()) {
            online.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + "<green>✔ You were granted <bold>Build Creative</bold> access (<yellow>" + durLabel
                    + "</yellow> | " + weLabel + ")! Use <yellow>/gmb</yellow> to toggle between Survival and Build Creative.</green>"));
        }
    }

    private void handleWorldEdit(CommandSender sender, String label, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + "<yellow>Usage: /" + label + " we <player|global> <on|off></yellow> <gray>(Global now: "
                    + (manager.isWorldEditEnabledGlobally() ? "<green>ON</green>" : "<red>OFF</red>") + ")</gray>"));
            return;
        }
        String targetArg = args[1];
        String toggleArg = args[2].toLowerCase(Locale.ROOT);
        boolean enable;
        if (toggleArg.equals("on") || toggleArg.equals("true") || toggleArg.equals("enable")) {
            enable = true;
        } else if (toggleArg.equals("off") || toggleArg.equals("false") || toggleArg.equals("disable")) {
            enable = false;
        } else {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>✖ Use <white>on</white> or <white>off</white>.</red>"));
            return;
        }

        if (targetArg.equalsIgnoreCase("global") || targetArg.equalsIgnoreCase("all")) {
            manager.setWorldEditEnabledGlobally(enable);
            sender.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + (enable
                    ? "<green>✔ Build Creative WorldEdit is now <bold>ENABLED</bold> globally (applies to builders with WE: ON).</green>"
                    : "<red>✔ Build Creative WorldEdit is now <bold>DISABLED</bold> globally for all builders.</red>")));
            return;
        }

        OfflinePlayer target = resolvePlayer(targetArg);
        if (target == null || target.getUniqueId() == null) {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>✖ Player not found: <white>" + TextUtil.escape(targetArg) + "</white></red>"));
            return;
        }
        String targetName = target.getName() != null ? target.getName() : targetArg;
        if (!manager.setPlayerWorldEdit(target.getUniqueId(), targetName, enable)) {
            // Auto-grant permanent Build Creative if they didn't have a DB grant yet? No — tell admin cleanly!
            sender.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + "<yellow><white>" + TextUtil.escape(targetName)
                    + "</white> does not have a Build Creative grant yet. Run <white>/" + label + " grant "
                    + TextUtil.escape(targetName) + " permanent " + (enable ? "we:on" : "we:off") + "</white> first.</yellow>"));
            return;
        }

        sender.sendMessage(TextUtil.mm(plugin.getPrefix()
                + "<green>✔ Set Build Creative WorldEdit for <white>" + TextUtil.escape(targetName) + "</white> to "
                + (enable ? "<aqua><bold>ON</bold></aqua>" : "<red><bold>OFF</bold></red>") + ".</green>"));
        Player online = target.getPlayer();
        if (online != null && online.isOnline()) {
            online.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + (enable
                    ? "<aqua>✔ WorldEdit has been <bold>ENABLED</bold> for your Build Creative mode!</aqua>"
                    : "<red>✖ WorldEdit has been <bold>DISABLED</bold> for your Build Creative mode.</red>")));
        }
    }

    private void handleRevoke(CommandSender sender, String label, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<yellow>Usage: /" + label + " revoke <player></yellow>"));
            return;
        }
        OfflinePlayer target = resolvePlayer(args[1]);
        if (target == null || target.getUniqueId() == null) {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>✖ Player not found: <white>" + TextUtil.escape(args[1]) + "</white></red>"));
            return;
        }
        String targetName = target.getName() != null ? target.getName() : args[1];
        boolean removed = manager.revoke(target.getUniqueId());
        if (removed) {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + "<green>✔ Revoked Build Creative from <white>" + TextUtil.escape(targetName) + "</white>.</green>"));
        } else {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + "<yellow>No active DB grant found for <white>" + TextUtil.escape(targetName)
                    + "</white> (if they have permission <white>sitakobuildcreative.use</white>, remove it via /pperm or /rank perm).</yellow>"));
        }
    }

    private void handleForceSurvival(CommandSender sender, String label, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<yellow>Usage: /" + label + " forcesurvival <player></yellow>"));
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>✖ Player must be online.</red>"));
            return;
        }
        if (manager.exitBuildCreative(target, false)) {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + "<green>✔ Forced <white>" + TextUtil.escape(target.getName()) + "</white> back to Survival.</green>"));
        } else {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + "<yellow><white>" + TextUtil.escape(target.getName()) + "</white> is not currently in Build Creative.</yellow>"));
        }
    }

    private void handleList(CommandSender sender) {
        Collection<GrantRecord> grants = manager.listActiveGrants();
        sender.sendMessage(TextUtil.mm(plugin.getPrefix()
                + "<gold><bold>Build Creative Roster</bold></gold> <gray>(Active now: <green>"
                + manager.getActiveBuilderIds().size() + "</green> | Global WE: "
                + (manager.isWorldEditEnabledGlobally() ? "<aqua>ON</aqua>" : "<red>OFF</red>")
                + " | Tracked blocks: <aqua>" + plugin.getDatabase().getTotalTrackedCreativeBlocks() + "</aqua>)</gray>"));
        if (grants.isEmpty()) {
            sender.sendMessage(TextUtil.mm("<gray>  No granted builders in database. (Players with permission <white>sitakobuildcreative.use</white> can also toggle.)</gray>"));
            return;
        }
        for (GrantRecord rec : grants) {
            boolean activeNow = manager.isInBuildCreative(rec.uuid());
            String status = activeNow ? "<green>[IN BUILD CREATIVE]</green>" : "<gray>[Survival/Offline]</gray>";
            String weStatus = rec.worldEditEnabled() ? "<aqua>[WE: ON]</aqua>" : "<dark_gray>[WE: OFF]</dark_gray>";
            sender.sendMessage(TextUtil.mm("<gray> • </gray><white>" + TextUtil.escape(rec.playerName())
                    + "</white> " + status + " " + weStatus + " <dark_gray>|</dark_gray> <yellow>" + TimeUtil.formatRemaining(rec.expiresAt())
                    + "</yellow> <dark_gray>(by " + TextUtil.escape(rec.grantedBy()) + ")</dark_gray>"));
        }
    }

    private void handleInfo(CommandSender sender, String label, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<yellow>Usage: /" + label + " info <player></yellow>"));
            return;
        }
        OfflinePlayer target = resolvePlayer(args[1]);
        if (target == null || target.getUniqueId() == null) {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>✖ Player not found.</red>"));
            return;
        }
        String name = target.getName() != null ? target.getName() : args[1];
        UUID uuid = target.getUniqueId();
        GrantRecord rec = manager.getGrant(uuid);
        boolean active = manager.isInBuildCreative(uuid);
        int blocks = plugin.getDatabase().countCreativeBlocksByPlayer(name);
        boolean hasPerm = target.getPlayer() != null && target.getPlayer().hasPermission("sitakobuildcreative.use");

        sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<gold><bold>Builder Info: <white>" + TextUtil.escape(name) + "</white></bold></gold>"));
        sender.sendMessage(TextUtil.mm("<gray> • Mode Now: </gray>" + (active ? "<green>Build Creative</green>" : "<yellow>Survival / Offline</yellow>")));
        sender.sendMessage(TextUtil.mm("<gray> • DB Grant: </gray>" + (rec != null
                ? "<green>Yes</green> <dark_gray>(" + TimeUtil.formatRemaining(rec.expiresAt()) + ", by " + TextUtil.escape(rec.grantedBy()) + ")</dark_gray>"
                : "<red>None</red>")));
        sender.sendMessage(TextUtil.mm("<gray> • WorldEdit: </gray>" + (rec != null && rec.worldEditEnabled()
                ? "<aqua>ON</aqua>" : "<red>OFF</red>")
                + " <dark_gray>(Global: " + (manager.isWorldEditEnabledGlobally() ? "ON" : "OFF") + ")</dark_gray>"));
        sender.sendMessage(TextUtil.mm("<gray> • Permission Node: </gray>" + (hasPerm ? "<green>sitakobuildcreative.use</green>" : "<gray>Not set / Offline</gray>")));
        sender.sendMessage(TextUtil.mm("<gray> • Tracked Creative Blocks: </gray><aqua>" + blocks + "</aqua>"));
    }

    private boolean requireAdmin(CommandSender sender) {
        if (!sender.hasPermission("sitakobuildcreative.admin")) {
            sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>✖ You need <white>sitakobuildcreative.admin</white> for that.</red>"));
            return false;
        }
        return true;
    }

    private void sendUsage(CommandSender sender, String label) {
        sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<gold>Commands:</gold>"));
        sender.sendMessage(TextUtil.mm("<yellow> /" + label + "</yellow> <gray>— Toggle between Survival & Build Creative</gray>"));
        if (sender.hasPermission("sitakobuildcreative.admin")) {
            sender.sendMessage(TextUtil.mm("<yellow> /" + label + " grant <player> [duration] [we:on|we:off]</yellow> <gray>— Grant Build Creative</gray>"));
            sender.sendMessage(TextUtil.mm("<yellow> /" + label + " we <player|global> <on|off></yellow> <gray>— Toggle WorldEdit ON/OFF for a builder or globally</gray>"));
            sender.sendMessage(TextUtil.mm("<yellow> /" + label + " revoke <player></yellow> <gray>— Revoke access & return to Survival</gray>"));
            sender.sendMessage(TextUtil.mm("<yellow> /" + label + " forcesurvival <player></yellow> <gray>— Force player back to Survival</gray>"));
            sender.sendMessage(TextUtil.mm("<yellow> /" + label + " list | info <player> | reload</yellow>"));
        }
    }

    private static OfflinePlayer resolvePlayer(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return online;
        }
        return Bukkit.getOfflinePlayer(name);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            List<String> subs = new ArrayList<>(List.of("survival", "creative"));
            if (sender.hasPermission("sitakobuildcreative.admin")) {
                subs.addAll(List.of("grant", "we", "revoke", "forcesurvival", "list", "info", "reload"));
            }
            String pref = args[0].toLowerCase(Locale.ROOT);
            for (String s : subs) {
                if (s.startsWith(pref)) out.add(s);
            }
        } else if (args.length == 2 && sender.hasPermission("sitakobuildcreative.admin")) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("grant") || sub.equals("revoke") || sub.equals("forcesurvival") || sub.equals("info") || sub.equals("we") || sub.equals("worldedit")) {
                String pref = args[1].toLowerCase(Locale.ROOT);
                if ((sub.equals("we") || sub.equals("worldedit")) && "global".startsWith(pref)) {
                    out.add("global");
                }
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.getName().toLowerCase(Locale.ROOT).startsWith(pref)) {
                        out.add(p.getName());
                    }
                }
            }
        } else if (args.length == 3 && sender.hasPermission("sitakobuildcreative.admin")) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            String pref = args[2].toLowerCase(Locale.ROOT);
            if (sub.equals("grant")) {
                for (String d : List.of("permanent", "1h", "12h", "1d", "7d", "30d", "we:on", "we:off")) {
                    if (d.startsWith(pref)) out.add(d);
                }
            } else if (sub.equals("we") || sub.equals("worldedit")) {
                for (String opt : List.of("on", "off")) {
                    if (opt.startsWith(pref)) out.add(opt);
                }
            }
        } else if (args.length == 4 && sender.hasPermission("sitakobuildcreative.admin")
                && args[0].equalsIgnoreCase("grant")) {
            String pref = args[3].toLowerCase(Locale.ROOT);
            for (String opt : List.of("we:on", "we:off")) {
                if (opt.startsWith(pref)) out.add(opt);
            }
        }
        return out;
    }
}
