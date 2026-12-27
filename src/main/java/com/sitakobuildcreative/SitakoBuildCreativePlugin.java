package com.sitakobuildcreative;

import com.sitakobuildcreative.command.BuildCreativeCommand;
import com.sitakobuildcreative.database.BuildCreativeDatabase;
import com.sitakobuildcreative.listener.BuildProtectionListener;
import com.sitakobuildcreative.manager.BuildCreativeManager;
import com.sitakobuildcreative.policy.BuildPolicy;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.SQLException;
import java.util.logging.Level;

/**
 * Main entrypoint for SitakoBuildCreative (Paper 1.20.1 / Java 17).
 */
public final class SitakoBuildCreativePlugin extends JavaPlugin {

    private BuildCreativeDatabase database;
    private BuildPolicy policy;
    private BuildCreativeManager manager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        policy = BuildPolicy.fromConfig(getConfig());

        database = new BuildCreativeDatabase(new File(getDataFolder(), "buildcreative.db"), getLogger());
        try {
            database.init();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Failed to initialize SQLite database! Disabling SitakoBuildCreative.", e);
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        manager = new BuildCreativeManager(this, database);
        manager.start();

        Bukkit.getPluginManager().registerEvents(new BuildProtectionListener(this, manager, database), this);

        PluginCommand cmd = getCommand("buildcreative");
        if (cmd != null) {
            BuildCreativeCommand executor = new BuildCreativeCommand(this, manager);
            cmd.setExecutor(executor);
            cmd.setTabCompleter(executor);
        }

        getLogger().info("SitakoBuildCreative v" + getDescription().getVersion()
                + " enabled! Tracked creative blocks: " + database.getTotalTrackedCreativeBlocks());
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            manager.stop();
        }
        if (database != null) {
            database.close();
        }
        getLogger().info("SitakoBuildCreative disabled cleanly.");
    }

    public void reloadAll() {
        reloadConfig();
        policy = BuildPolicy.fromConfig(getConfig());
        if (manager != null) {
            manager.reloadGrantCache();
            manager.syncAllActiveWorldEditAttachments();
        }
    }

    public String getPrefix() {
        return getConfig().getString("prefix", "<dark_gray>[<green>SitakoBuild</green>]</dark_gray> ");
    }

    public BuildCreativeDatabase getDatabase() {
        return database;
    }

    public BuildPolicy getPolicy() {
        return policy;
    }

    public BuildCreativeManager getManager() {
        return manager;
    }
}
