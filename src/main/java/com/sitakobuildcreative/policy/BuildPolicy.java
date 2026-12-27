package com.sitakobuildcreative.policy;

import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Pure policy rules for SitakoBuildCreative (item/block blacklists, break blacklists,
 * world checks, and blocked commands). Unit-testable without a running Bukkit server.
 */
public final class BuildPolicy {

    private final Set<String> blockedItems;
    private final Set<String> blockedItemSuffixes;
    private final Set<String> blockedBreakBlocks;
    private final Set<String> blockedCommands;
    private final Set<String> allowedWorlds;
    private final Set<String> blockedWorlds;

    public BuildPolicy(
            Collection<String> blockedItems,
            Collection<String> blockedItemSuffixes,
            Collection<String> blockedBreakBlocks,
            Collection<String> blockedCommands,
            Collection<String> allowedWorlds,
            Collection<String> blockedWorlds
    ) {
        this.blockedItems = toUpperSet(blockedItems);
        this.blockedItemSuffixes = toUpperSet(blockedItemSuffixes);
        this.blockedBreakBlocks = toUpperSet(blockedBreakBlocks);
        this.blockedCommands = toLowerSet(blockedCommands);
        this.allowedWorlds = toLowerSet(allowedWorlds);
        this.blockedWorlds = toLowerSet(blockedWorlds);
    }

    public static BuildPolicy fromConfig(FileConfiguration cfg) {
        return new BuildPolicy(
                cfg.getStringList("blocked-items"),
                cfg.getStringList("blocked-item-suffixes"),
                cfg.getStringList("blocked-break-blocks"),
                cfg.getStringList("blocked-commands"),
                cfg.getStringList("session.allowed-worlds"),
                cfg.getStringList("session.blocked-worlds")
        );
    }

    public boolean isItemBlocked(Material material) {
        return material != null && isItemNameBlocked(material.name());
    }

    public boolean isItemNameBlocked(String materialName) {
        if (materialName == null || materialName.isBlank()) {
            return false;
        }
        String upper = materialName.trim().toUpperCase(Locale.ROOT);
        if (blockedItems.contains(upper)) {
            return true;
        }
        for (String suffix : blockedItemSuffixes) {
            if (upper.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    public boolean isBreakBlocked(Material material) {
        return material != null && blockedBreakBlocks.contains(material.name().toUpperCase(Locale.ROOT));
    }

    public boolean isWorldAllowed(String worldName) {
        if (worldName == null || worldName.isBlank()) {
            return false;
        }
        String low = worldName.trim().toLowerCase(Locale.ROOT);
        if (blockedWorlds.contains(low)) {
            return false;
        }
        return allowedWorlds.isEmpty() || allowedWorlds.contains(low);
    }

    /**
     * Checks whether a raw chat command line (e.g. "/essentials:shop" or "/ah sell 100") is blocked in Build Creative.
     */
    public boolean isCommandBlocked(String rawMessage) {
        if (rawMessage == null || !rawMessage.startsWith("/")) {
            return false;
        }
        String trimmed = rawMessage.substring(1).trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        int space = trimmed.indexOf(' ');
        String firstToken = (space >= 0 ? trimmed.substring(0, space) : trimmed).toLowerCase(Locale.ROOT);
        int colon = firstToken.lastIndexOf(':');
        String baseCmd = colon >= 0 ? firstToken.substring(colon + 1) : firstToken;

        // Always allow SitakoBuildCreative's own toggle commands
        if (baseCmd.equals("buildcreative") || baseCmd.equals("bcreative")
                || baseCmd.equals("buildmode") || baseCmd.equals("gmb") || baseCmd.equals("creativebuild")) {
            return false;
        }
        return blockedCommands.contains(baseCmd);
    }

    /**
     * Returns true if the raw command is a WorldEdit command (e.g. //wand, //set, /worldedit:wand, /brush, /br, /mask).
     */
    public static boolean isWorldEditCommand(String rawMessage) {
        if (rawMessage == null || !rawMessage.startsWith("/")) {
            return false;
        }
        String trimmed = rawMessage.substring(1).trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        int space = trimmed.indexOf(' ');
        String firstToken = (space >= 0 ? trimmed.substring(0, space) : trimmed).toLowerCase(Locale.ROOT);
        if (firstToken.startsWith("/") || firstToken.startsWith("worldedit:") || firstToken.startsWith("fastasyncworldedit:")) {
            return true;
        }
        int colon = firstToken.lastIndexOf(':');
        String base = colon >= 0 ? firstToken.substring(colon + 1) : firstToken;
        return base.equals("we") || base.equals("worldedit") || base.equals("brush") || base.equals("br")
                || base.equals("mask") || base.equals("gmask") || base.equals("mat") || base.equals("material")
                || base.equals("tool") || base.equals("repl") || base.equals("thru") || base.equals("jumpto")
                || base.equals("ascend") || base.equals("descend") || base.equals("ceil") || base.equals("up");
    }

    private static Set<String> toUpperSet(Collection<String> src) {
        Set<String> out = new HashSet<>();
        if (src != null) {
            for (String s : src) {
                if (s != null && !s.isBlank()) {
                    out.add(s.trim().toUpperCase(Locale.ROOT));
                }
            }
        }
        return out;
    }

    private static Set<String> toLowerSet(Collection<String> src) {
        Set<String> out = new HashSet<>();
        if (src != null) {
            for (String s : src) {
                if (s != null && !s.isBlank()) {
                    out.add(s.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        return out;
    }
}
