package com.xanderland.br.core;

import org.bukkit.Bukkit;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.projectiles.ProjectileSource;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Blocks all player-versus-player damage outside the PvP phase. */
public final class GraceListener implements Listener {
    private final BattleRoyaleCorePlugin plugin;
    private final Map<UUID, Long> lastNotice = new ConcurrentHashMap<>();

    public GraceListener(BattleRoyaleCorePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim) || pvpAllowed()) {
            return;
        }
        Player attacker = resolvePlayer(event.getDamager());
        if (attacker == null || attacker.getUniqueId().equals(victim.getUniqueId())) {
            return;
        }
        event.setCancelled(true);
        notify(victim);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player victim) || pvpAllowed()) {
            return;
        }
        // These causes have no direct damager entity in the damage event and are PvP-only
        // on this arena. Fall, fire, lava, void, drowning, starvation etc. remain active.
        switch (event.getCause()) {
            case THORNS, MAGIC, POISON, WITHER -> {
                event.setCancelled(true);
                notify(victim);
            }
            default -> {
                // Environmental damage must continue to work.
            }
        }
    }

    private boolean pvpAllowed() {
        MatchManager manager = plugin.getManager();
        return manager != null && manager.isPvpEnabled();
    }

    private Player resolvePlayer(Entity damager) {
        if (damager instanceof Player player) {
            return player;
        }
        if (damager instanceof Projectile projectile) {
            return toPlayer(projectile.getShooter());
        }
        if (damager instanceof TNTPrimed tnt) {
            Entity source = tnt.getSource();
            return source instanceof Player player ? player : null;
        }
        if (damager instanceof AreaEffectCloud cloud) {
            return toPlayer(cloud.getSource());
        }
        return null;
    }

    private Player toPlayer(ProjectileSource source) {
        return source instanceof Player player ? player : null;
    }

    private void notify(Player victim) {
        long now = System.currentTimeMillis();
        Long previous = lastNotice.get(victim.getUniqueId());
        if (previous != null && now - previous < 3000L) {
            return;
        }
        lastNotice.put(victim.getUniqueId(), now);
        victim.sendMessage("§c[BR] Player damage is disabled until the grace period ends.");
    }

    public void clear() {
        lastNotice.clear();
    }
}
