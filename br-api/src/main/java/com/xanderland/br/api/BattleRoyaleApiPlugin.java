package com.xanderland.br.api;

import org.bukkit.plugin.java.JavaPlugin;

/**
 * Marker plugin that owns the shared Battle Royale API classes.
 * Other BR plugins hard-depend on this plugin so service interfaces share one classloader.
 */
public final class BattleRoyaleApiPlugin extends JavaPlugin {
    @Override
    public void onEnable() {
        getLogger().info("BattleRoyaleAPI " + getDescription().getVersion() + " enabled");
    }

    @Override
    public void onDisable() {
        getLogger().info("BattleRoyaleAPI disabled");
    }
}
