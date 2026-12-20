package com.xanderland.br.lifesteal;

import com.xanderland.br.api.BRAPI;
import com.xanderland.br.api.LifestealService;
import com.xanderland.br.api.StatsService;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public final class BattleRoyaleLifestealPlugin extends JavaPlugin {
    private StatsService stats;
    private LifestealServiceImpl service;
    private BukkitTask displayTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        try {
            stats = BRAPI.requireService(StatsService.class);
        } catch (IllegalStateException e) {
            getLogger().severe(e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        service = new LifestealServiceImpl(this, stats);
        BRAPI.register(LifestealService.class, service);
        Bukkit.getServicesManager().register(LifestealService.class, service, this, ServicePriority.Highest);
        getServer().getPluginManager().registerEvents(new LifestealListener(this), this);

        if (getConfig().getBoolean("display.action-bar", true)) {
            long interval = Math.max(5, getConfig().getLong("display.action-bar-interval-ticks", 20));
            displayTask = getServer().getScheduler().runTaskTimer(this, () -> {
                for (Player player : Bukkit.getOnlinePlayers()) {
                    if (service.isEliminated(player)) {
                        player.sendActionBar("§7Eliminated — spectating");
                    } else {
                        player.sendActionBar(service.formatHearts(player));
                    }
                }
            }, 20L, interval);
        }

        if (getCommand("hearts") != null) {
            getCommand("hearts").setExecutor(this);
        }
        if (getCommand("lifesteal") != null) {
            getCommand("lifesteal").setExecutor(this);
        }
        getLogger().info("Lifesteal ready: " + service.getStartHearts() + " starting hearts");
    }

    @Override
    public void onDisable() {
        if (service != null) {
            BRAPI.unregister(LifestealService.class, service);
        }
        if (displayTask != null) {
            displayTask.cancel();
        }
    }

    public LifestealServiceImpl getService() {
        return service;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("hearts")) {
            if (args.length > 0 && sender.hasPermission("br.admin")) {
                Player target = Bukkit.getPlayerExact(args[0]);
                if (target == null) {
                    sender.sendMessage("§cPlayer not online: " + args[0]);
                    return true;
                }
                sender.sendMessage(target.getName() + ": " + service.formatHearts(target));
                return true;
            }
            if (!(sender instanceof Player player)) {
                sender.sendMessage("Usage: hearts <player>");
                return true;
            }
            player.sendMessage("§6Your hearts: " + service.formatHearts(player));
            return true;
        }

        if (!command.getName().equalsIgnoreCase("lifesteal")) {
            return false;
        }
        if (!sender.hasPermission("br.admin")) {
            sender.sendMessage("§cYou do not have permission to administer lifesteal.");
            return true;
        }
        if (args.length == 0) {
            sender.sendMessage("Usage: lifesteal <reload|set|reset> [player] [hearts]");
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "reload" -> {
                reloadConfig();
                sender.sendMessage("§aLifesteal config reloaded. Numeric heart limits require a server restart.");
            }
            case "set" -> {
                if (args.length < 3) {
                    sender.sendMessage("Usage: lifesteal set <player> <hearts>");
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage("§cPlayer not online: " + args[1]);
                    return true;
                }
                try {
                    double hearts = Double.parseDouble(args[2]);
                    service.setHearts(target, hearts, "admin set");
                    sender.sendMessage("§aSet " + target.getName() + " to " + service.formatHearts(target));
                } catch (NumberFormatException e) {
                    sender.sendMessage("§cHearts must be a number.");
                }
            }
            case "reset" -> {
                if (args.length < 2) {
                    sender.sendMessage("Usage: lifesteal reset <player>");
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage("§cPlayer not online: " + args[1]);
                    return true;
                }
                service.resetForMatch(target);
                sender.sendMessage("§aReset " + target.getName() + " to " + service.formatHearts(target));
            }
            default -> sender.sendMessage("Usage: lifesteal <reload|set|reset> [player] [hearts]");
        }
        return true;
    }
}
