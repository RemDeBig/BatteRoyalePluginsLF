package com.xanderland.br.lifesteal;

import com.xanderland.br.api.BRAPI;
import com.xanderland.br.api.MatchService;
import com.xanderland.br.api.StatsService;
import com.xanderland.br.api.WorldAwareLocations;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

public final class LifestealListener implements Listener {
    private final BattleRoyaleLifestealPlugin plugin;

    public LifestealListener(BattleRoyaleLifestealPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        Entity damager = event.getDamager();
        Player attacker = null;
        if (damager instanceof Player player) {
            attacker = player;
        } else if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            attacker = shooter;
        }
        if (attacker == null) {
            return;
        }
        if (attacker.getUniqueId().equals(victim.getUniqueId())) {
            return;
        }
        plugin.getService().recordAttack(attacker, victim);
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        LifestealServiceImpl service = plugin.getService();
        StatsService stats = BRAPI.service(StatsService.class);
        MatchService match = BRAPI.service(MatchService.class);

        Entity causing = event.getDamageSource().getCausingEntity();
        Entity direct = event.getDamageSource().getDirectEntity();
        Player killer = causing instanceof Player player ? player : null;
        if (killer == null && direct instanceof Player player) {
            killer = player;
        }
        if (killer == null && match != null && match.isInMatch(victim) && !match.isGraceActive()) {
            killer = service.getCreditedKiller(victim);
        }
        if (match != null && match.isGraceActive()) {
            killer = null;
        }
        if (killer != null && killer.getUniqueId().equals(victim.getUniqueId())) {
            killer = null;
        }

        if (killer != null && !killer.getUniqueId().equals(victim.getUniqueId())
                && (match == null || match.isInMatch(victim))) {
            service.transferOnPlayerKill(killer, victim);
        }

        if (stats != null) {
            stats.addDeath(victim.getUniqueId());
        }

        event.setKeepInventory(false);
        event.setKeepLevel(false);

        if (service.getHearts(victim) <= 0.0001) {
            service.markEliminated(victim.getUniqueId());
            if (match != null && match.isInMatch(victim)) {
                final Player finalKiller = killer;
                Bukkit.getScheduler().runTask(plugin, () ->
                        match.eliminate(victim, finalKiller == null ? "died" : "killed by " + finalKiller.getName()));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        MatchService match = BRAPI.service(MatchService.class);
        LifestealServiceImpl service = plugin.getService();

        Location respawn;
        if (service.isEliminated(player)) {
            respawn = match == null ? null : match.lobbySpawn();
        } else if (match != null && match.isInMatch(player)) {
            // nextSpawn() is world-aware and always returns an arena-world location
            // (or a safe lobby fallback if the arena world is unavailable).
            respawn = match.nextSpawn(player);
        } else {
            respawn = null;
        }
        if (WorldAwareLocations.usable(respawn)) {
            event.setRespawnLocation(respawn);
        } else {
            plugin.getLogger().warning("No usable respawn location for " + player.getName()
                    + "; leaving the server default respawn in place.");
        }
    }
}
