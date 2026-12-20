package com.xanderland.br.core;

import com.xanderland.br.api.BRAPI;
import com.xanderland.br.api.LifestealService;
import com.xanderland.br.api.MatchService;
import com.xanderland.br.api.PlayerIdentity;
import com.xanderland.br.api.StatsService;
import com.xanderland.br.api.WorldAwareLocations;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class BattleRoyaleCorePlugin extends JavaPlugin {
    private MatchManager manager;
    private GraceListener graceListener;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        try {
            StatsService stats = BRAPI.requireService(StatsService.class);
            LifestealService lifesteal = BRAPI.requireService(LifestealService.class);
            manager = new MatchManager(this, stats, lifesteal);
        } catch (Exception e) {
            getLogger().severe("Battle Royale core could not start: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        BRAPI.register(MatchService.class, manager);
        Bukkit.getServicesManager().register(MatchService.class, manager, this, ServicePriority.Highest);
        graceListener = new GraceListener(this);
        getServer().getPluginManager().registerEvents(new CoreListener(this), this);
        getServer().getPluginManager().registerEvents(graceListener, this);
        if (getCommand("br") != null) {
            getCommand("br").setExecutor(this);
        }
        if (getCommand("brs8diag") != null) {
            getCommand("brs8diag").setExecutor(this);
        }
        manager.start();
        getLogger().info("Battle Royale core enabled");
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            BRAPI.unregister(MatchService.class, manager);
            manager.shutdown();
        }
        if (graceListener != null) {
            graceListener.clear();
        }
    }

    public MatchManager getManager() {
        return manager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = command.getName().toLowerCase(Locale.ROOT);
        if (name.equals("brs8diag")) {
            return handleDiag(sender, args);
        }
        if (!name.equals("br")) {
            return false;
        }
        if (!sender.hasPermission("br.admin")) {
            sender.sendMessage("§cYou do not have permission to administer Battle Royale.");
            return true;
        }
        if (args.length == 0) {
            usage(sender);
            return true;
        }
        if (manager == null) {
            sender.sendMessage("§cBattle Royale core is not enabled.");
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "start" -> {
                manager.forceStart();
                sender.sendMessage("§aMatch force-started.");
            }
            case "stop" -> manager.stopMatch();
            case "reset" -> manager.resetNow();
            case "grace" -> handleGrace(sender, args);
            case "status" -> sender.sendMessage(String.format(
                    "§6[BR] §fState %s §8| §fAlive %d §8| §fBorder %.0f §8| §fElapsed %ds §8| §fGrace %s §8| §fPvP %s §8| §fBorder %s",
                    manager.getState(), manager.aliveCount(), manager.getBorderSize(), manager.getElapsed(),
                    manager.getGraceStatus(), manager.isPvpEnabled() ? "on" : "off", manager.getBorderStatus()));
            case "border" -> {
                if (args.length < 2) {
                    sender.sendMessage("Usage: br border <size>");
                    return true;
                }
                try {
                    manager.setBorderSize(Double.parseDouble(args[1]));
                } catch (NumberFormatException e) {
                    sender.sendMessage("§cBorder size must be a number.");
                }
            }
            case "spawn" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage("Run br spawn as a player.");
                    return true;
                }
                player.teleport(manager.nextSpawn(player));
                sender.sendMessage("§aTeleported to a randomized arena spawn.");
            }
            case "reload" -> {
                reloadConfig();
                sender.sendMessage("§aConfig reloaded. Most match settings require a server restart.");
            }
            default -> usage(sender);
        }
        return true;
    }

    /** Isolated-only diagnostics. Disabled by default in the production-equivalent config. */
    private boolean handleDiag(CommandSender sender, String[] args) {
        if (!getConfig().getBoolean("dev.test-commands", false)) {
            sender.sendMessage("§cStage 8 diagnostics are disabled.");
            return true;
        }
        if (!sender.hasPermission("br.admin")) {
            sender.sendMessage("§cYou do not have permission to run Stage 8 diagnostics.");
            return true;
        }
        String sub = args.length == 0 ? "world" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "world" -> {
                World arena = Bukkit.getWorld("arena");
                World other = Bukkit.getWorld("testworld");
                if (arena == null || other == null) {
                    diag(sender, "worlds_missing arena=" + (arena != null) + " testworld=" + (other != null));
                    break;
                }
                Location a = new Location(arena, 0.5, 70, 0.5);
                Location b = new Location(arena, 1.5, 70, 0.5);
                Location c = new Location(other, 0.5, 70, 0.5);
                Location nullWorld = new Location(null, 0.5, 70, 0.5);
                diag(sender, "same_world_distance=" + WorldAwareLocations.safeDistanceSquared(a, b) + " (expect 1.0)");
                diag(sender, "cross_world_distance=" + WorldAwareLocations.safeDistanceSquared(a, c) + " (expect NaN)");
                diag(sender, "cross_world_within10=" + WorldAwareLocations.within(a, c, 10) + " (expect false)");
                diag(sender, "same_world_within10=" + WorldAwareLocations.within(a, b, 10) + " (expect true)");
                diag(sender, "null_world_usable=" + WorldAwareLocations.usable(nullWorld) + " (expect false)");
            }
            case "spawn" -> {
                World arena = Bukkit.getWorld("arena");
                World other = Bukkit.getWorld("testworld");
                if (arena == null || other == null) {
                    diag(sender, "worlds_missing arena=" + (arena != null) + " testworld=" + (other != null));
                    break;
                }
                Location candidate = new Location(arena, 10.5, 70, 10.5);
                Location cross = new Location(other, 10.5, 70, 10.5);
                Location same = new Location(arena, 10.5, 70, 10.5);
                boolean crossAccepted = !manager.isSpawnTooClose(candidate, List.of(cross));
                boolean sameBlocked = manager.isSpawnTooClose(candidate, List.of(same));
                diag(sender, "cross_world_candidate_accepted=" + crossAccepted + " (expect true, no exception)");
                diag(sender, "same_world_candidate_blocked=" + sameBlocked + " (expect true)");
                diag(sender, "skippedCrossWorld=" + WorldAwareLocations.skippedCrossWorld());
            }
            case "identity" -> {
                UUID javaId = UUID.nameUUIDFromBytes(
                        "OfflinePlayer:S8JavaDiag".getBytes(StandardCharsets.UTF_8));
                UUID bedrockId = new UUID(0L, 2533274790477223L);
                UUID nil = new UUID(0L, 0L);
                diag(sender, "java=" + PlayerIdentity.key(javaId) + " type=" + PlayerIdentity.of(javaId).type());
                diag(sender, "bedrock=" + PlayerIdentity.key(bedrockId) + " type=" + PlayerIdentity.of(bedrockId).type());
                diag(sender, "nil=" + PlayerIdentity.key(nil) + " type=" + PlayerIdentity.of(nil).type());
            }
            case "counters" -> diag(sender, "skippedCrossWorld=" + WorldAwareLocations.skippedCrossWorld()
                    + " skippedInvalid=" + WorldAwareLocations.skippedInvalid());
            case "where" -> {
                if (args.length < 2) {
                    sender.sendMessage("Usage: /brs8diag where <player>");
                    break;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    diag(sender, "where " + args[1] + " = OFFLINE");
                } else {
                    Location loc = target.getLocation();
                    diag(sender, "where " + args[1] + " world=" + target.getWorld().getName()
                            + " loc=" + loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ());
                }
            }
            default -> sender.sendMessage("Usage: /brs8diag <world|spawn|identity|counters|where>");
        }
        return true;
    }

    private void diag(CommandSender sender, String line) {
        String full = "[S8DIAG] " + line;
        getLogger().info(full);
        sender.sendMessage(full);
    }

    private void handleGrace(CommandSender sender, String[] args) {
        if (args.length == 1 || args[1].equalsIgnoreCase("status")) {
            sender.sendMessage(String.format(
                    "§6[BR] §fGrace %s §8| §fConfigured %ds §8| §fPvP %s",
                    manager.getGraceStatus(), manager.getGraceConfiguredSeconds(),
                    manager.isPvpEnabled() ? "on" : "off"));
            return;
        }
        switch (args[1].toLowerCase()) {
            case "end" -> {
                manager.endGrace();
                sender.sendMessage("§aGrace period ended if it was active.");
            }
            case "set" -> {
                if (args.length < 3) {
                    sender.sendMessage("Usage: br grace set <minutes>");
                    return;
                }
                try {
                    double minutes = Double.parseDouble(args[2]);
                    manager.setGraceSeconds((int) Math.round(minutes * 60.0));
                    sender.sendMessage("§aGrace period set to " + manager.getGraceConfiguredSeconds() + "s.");
                } catch (NumberFormatException e) {
                    sender.sendMessage("§cGrace minutes must be a number.");
                }
            }
            default -> sender.sendMessage("Usage: br grace <status|set|end>");
        }
    }

    private void usage(CommandSender sender) {
        sender.sendMessage("Usage: br <start|stop|reset|grace|border|spawn|status|reload>");
    }
}
