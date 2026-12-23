package com.xanderland.br.core;

import com.xanderland.br.api.MatchState;
import com.xanderland.br.api.WorldAwareLocations;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

public final class CoreListener implements Listener {
    private final BattleRoyaleCorePlugin plugin;

    public CoreListener(BattleRoyaleCorePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onJoin(PlayerJoinEvent event) {
        plugin.getManager().handleJoin(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onQuit(PlayerQuitEvent event) {
        plugin.clearStructureEditMode(event.getPlayer());
        plugin.getManager().handleQuit(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        MatchState state = plugin.getManager().getState();
        if (state != MatchState.LOBBY && state != MatchState.COUNTDOWN) {
            return;
        }
        var spawn = plugin.getManager().lobbySpawn();
        if (!WorldAwareLocations.usable(spawn)) {
            return;
        }
        if (!WorldAwareLocations.sameWorld(event.getTo(), spawn)) {
            event.setTo(spawn);
            return;
        }
        double radius = Math.max(10, plugin.getConfig().getDouble("match.lobby-radius", 40));
        double squared = WorldAwareLocations.safeDistanceSquared(event.getTo(), spawn);
        if (Double.isNaN(squared) || squared > radius * radius) {
            event.setTo(spawn);
            event.getPlayer().sendMessage("§c[BR] You cannot leave the lobby before the match starts.");
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        MatchState state = plugin.getManager().getState();
        if (state == MatchState.LOBBY && plugin.isStructureEditMode(event.getPlayer())) {
            return;
        }
        if (state != MatchState.MATCH) {
            event.setCancelled(true);
            return;
        }
        plugin.getManager().getArenaBuilder().recordEdit(event.getBlock());
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        MatchState state = plugin.getManager().getState();
        if (state == MatchState.LOBBY && plugin.isStructureEditMode(event.getPlayer())) {
            return;
        }
        if (state != MatchState.MATCH) {
            event.setCancelled(true);
            return;
        }
        plugin.getManager().getArenaBuilder().recordEdit(event.getBlock());
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (event.getPlayer().hasPermission("br.admin") || event.getPlayer().isOp()) {
            return;
        }
        String command = event.getMessage().trim();
        if (command.startsWith("/")) {
            command = command.substring(1);
        }
        String label = command.split("\\s+", 2)[0].toLowerCase(java.util.Locale.ROOT);
        int colon = label.lastIndexOf(':');
        String plain = colon >= 0 ? label.substring(colon + 1) : label;
        if (java.util.Set.of("pl", "plugins", "?", "help", "bukkit:?", "paper").contains(label)
                || java.util.Set.of("pl", "plugins", "?", "help").contains(plain)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage("§cThat command is not available here.");
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getPlayer().hasPermission("br.admin") || event.getPlayer().isOp()) {
            return;
        }
        ItemStack item = event.getItem();
        if (item != null && item.getType().name().endsWith("_SPAWN_EGG")) {
            event.setCancelled(true);
            event.getPlayer().sendMessage("§cSpawn eggs are disabled on this server.");
        }
    }
}
