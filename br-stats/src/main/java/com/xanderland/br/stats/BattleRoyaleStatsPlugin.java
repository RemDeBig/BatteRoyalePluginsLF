package com.xanderland.br.stats;

import com.xanderland.br.api.BRAPI;
import com.xanderland.br.api.PlayerRecord;
import com.xanderland.br.api.StatsService;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.UUID;

public final class BattleRoyaleStatsPlugin extends JavaPlugin {
    private SQLiteDatabase database;
    private StatsServiceImpl service;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getConfig().addDefault("defaults.hearts", 10.0);
        getConfig().options().copyDefaults(true);
        saveConfig();

        try {
            database = new SQLiteDatabase(
                    getConfig().getString("database.file", "plugins/BattleRoyaleStats/stats.db"),
                    getConfig().getInt("database.busy-timeout-ms", 10000));
            service = new StatsServiceImpl(this, database);
            service.seed(database.loadAll());
        } catch (Exception e) {
            getLogger().severe("Could not open Battle Royale stats database: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        BRAPI.register(StatsService.class, service);
        Bukkit.getServicesManager().register(StatsService.class, service, this, ServicePriority.Highest);
        if (getCommand("brstats") != null) {
            getCommand("brstats").setExecutor(this);
        }
        getLogger().info("Async SQLite stats ready (" + getConfig().getString("database.file") + ")");
    }

    @Override
    public void onDisable() {
        if (service != null) {
            BRAPI.unregister(StatsService.class, service);
            service.shutdown();
        }
        if (database != null) {
            try {
                database.close();
            } catch (Exception e) {
                getLogger().warning("Could not close stats database cleanly: " + e.getMessage());
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("brstats")) {
            return false;
        }
        if (!sender.hasPermission("br.admin")) {
            sender.sendMessage("§cYou do not have permission to view Battle Royale stats.");
            return true;
        }

        if (args.length == 0) {
            List<PlayerRecord> top = service == null ? List.of() : service.topKills(10);
            sender.sendMessage("§6Top Battle Royale kills");
            if (top.isEmpty()) {
                sender.sendMessage("§7No stats recorded yet.");
            }
            int rank = 1;
            for (PlayerRecord record : top) {
                sender.sendMessage(String.format("§e%d. §f%s §7kills=%d deaths=%d wins=%d hearts=%.0f",
                        rank++, record.getName(), record.getKills(), record.getDeaths(),
                        record.getWins(), record.getHearts()));
            }
            return true;
        }

        String targetName = args[0];
        Player online = Bukkit.getPlayerExact(targetName);
        UUID uuid = online != null ? online.getUniqueId() : null;
        List<PlayerRecord> matches = service == null ? List.of() : service.findByName(targetName);
        if (uuid != null) {
            // An exact UUID match takes precedence; names are display data only.
            matches.removeIf(record -> !record.getUuid().equals(uuid));
        }
        if (matches.isEmpty()) {
            sender.sendMessage("§cNo saved stats for " + targetName + ".");
            return true;
        }
        if (matches.size() > 1) {
            sender.sendMessage("§cAmbiguous name '" + targetName + "' — use a UUID instead:");
            for (PlayerRecord record : matches) {
                sender.sendMessage("§7  " + service.identity(record.getUuid()).source()
                        + " " + record.getUuid());
            }
            return true;
        }
        PlayerRecord found = matches.get(0);
        sender.sendMessage(String.format("§6%s §7[%s] §7kills=%d deaths=%d wins=%d matches=%d hearts=%.0f",
                found.getName(), service.identity(found.getUuid()).type(), found.getKills(),
                found.getDeaths(), found.getWins(), found.getMatches(), found.getHearts()));
        return true;
    }
}
