package com.xanderland.br.lifesteal;

import com.xanderland.br.api.BRAPI;
import com.xanderland.br.api.LifestealService;
import com.xanderland.br.api.PlayerIdentity;
import com.xanderland.br.api.MatchService;
import com.xanderland.br.api.StatsService;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class LifestealServiceImpl implements LifestealService {
    private static final double EPS = 0.0001;

    private final BattleRoyaleLifestealPlugin plugin;
    private final StatsService stats;

    private final double startHearts;
    private final double minHearts;
    private final double maxHearts;
    private final double stealPerKill;
    private final boolean resetOnMatchStart;

    private final long sameVictimCooldownMs;
    private final long killerWindowMs;
    private final int maxKillsPerWindow;
    private final long killerCreditMs;

    private final Set<UUID> eliminated = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, Long> lastGiftToVictim = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, List<Long>> killerKillTimes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Attack> lastAttacker = new ConcurrentHashMap<>();

    public LifestealServiceImpl(BattleRoyaleLifestealPlugin plugin, StatsService stats) {
        this.plugin = plugin;
        this.stats = stats;
        this.startHearts = clampConfig("hearts.start", 10, 1, 20);
        this.minHearts = clampConfig("hearts.min", 0, 0, 10);
        this.maxHearts = clampConfig("hearts.max", 20, 2, 100);
        this.stealPerKill = clampConfig("hearts.steal-per-kill", 1, 0.5, 5);
        this.resetOnMatchStart = plugin.getConfig().getBoolean("hearts.reset-on-match-start", true);
        this.sameVictimCooldownMs = Math.max(0, plugin.getConfig().getInt("protection.same-victim-cooldown-seconds", 60)) * 1000L;
        this.killerWindowMs = Math.max(1, plugin.getConfig().getInt("protection.killer-window-seconds", 60)) * 1000L;
        this.maxKillsPerWindow = Math.max(1, plugin.getConfig().getInt("protection.max-kills-per-window", 5));
        this.killerCreditMs = Math.max(1, plugin.getConfig().getInt("protection.killer-credit-seconds", 12)) * 1000L;
    }

    private double clampConfig(String path, double fallback, double low, double high) {
        double value = plugin.getConfig().getDouble(path, fallback);
        return Math.max(low, Math.min(high, value));
    }

    public double getStartHearts() { return startHearts; }
    public double getMinHearts() { return minHearts; }
    public double getMaxHearts() { return maxHearts; }

    @Override
    public double getHearts(Player player) {
        return stats.get(player.getUniqueId(), player.getName()).getHearts();
    }

    @Override
    public boolean setHearts(Player player, double hearts, String reason) {
        double clamped = Math.max(minHearts, Math.min(maxHearts, hearts));
        PlayerIdentity.validate(player.getUniqueId());
        stats.setHearts(player.getUniqueId(), clamped);
        stats.log("heart_change", player.getUniqueId(),
                PlayerIdentity.key(player.getUniqueId()) + " " + reason + " hearts=" + clamped);
        applyHealth(player, clamped);

        if (clamped <= minHearts + EPS) {
            eliminated.add(player.getUniqueId());
            MatchService match = BRAPI.service(MatchService.class);
            if (match != null && match.isInMatch(player)) {
                match.eliminate(player, reason == null ? "zero hearts" : reason);
            }
        } else {
            eliminated.remove(player.getUniqueId());
        }
        return true;
    }

    @Override
    public boolean addHearts(Player player, double delta, String reason) {
        return setHearts(player, getHearts(player) + delta, reason);
    }

    @Override
    public void resetForMatch(Player player) {
        if (!resetOnMatchStart) {
            return;
        }
        UUID uuid = player.getUniqueId();
        PlayerIdentity.validate(uuid);
        eliminated.remove(uuid);
        lastGiftToVictim.remove(uuid);
        killerKillTimes.remove(uuid);
        lastAttacker.remove(uuid);
        stats.resetMatch(uuid, startHearts);
        applyHealth(player, startHearts);
        stats.log("match_reset", uuid, "hearts=" + startHearts);
    }

    @Override
    public boolean isEliminated(Player player) {
        return eliminated.contains(player.getUniqueId());
    }

    @Override
    public boolean isEliminated(UUID uuid) {
        return eliminated.contains(uuid);
    }

    @Override
    public void markEliminated(UUID uuid) {
        eliminated.add(uuid);
    }

    @Override
    public String formatHearts(Player player) {
        double hearts = getHearts(player);
        int full = (int) Math.floor(hearts + EPS);
        boolean half = hearts - full >= 0.5;
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < full; i++) {
            builder.append("§c❤");
        }
        if (half) {
            builder.append("§e❤");
        }
        if (builder.length() == 0) {
            builder.append("§7❤");
        }
        builder.append("§f ").append(String.format("%.1f", hearts))
                .append("§7/").append((int) maxHearts);
        return builder.toString();
    }

    @Override
    public boolean transferOnPlayerKill(Player killer, Player victim) {
        if (killer == null || victim == null || killer.getUniqueId().equals(victim.getUniqueId())) {
            return false;
        }
        UUID killerId = killer.getUniqueId();
        UUID victimId = victim.getUniqueId();
        PlayerIdentity.validate(killerId);
        PlayerIdentity.validate(victimId);
        if (isEliminated(killerId) || isEliminated(victimId)) {
            return false;
        }

        long now = System.currentTimeMillis();
        Long lastGift = lastGiftToVictim.get(victimId);
        if (lastGift != null && now - lastGift < sameVictimCooldownMs) {
            stats.log("heart_farm_blocked", victimId, "killer=" + killer.getName()
                    + " killerIdentity=" + PlayerIdentity.key(killerId));
            return false;
        }

        List<Long> killTimes = killerKillTimes.computeIfAbsent(killerId, key -> new ArrayList<>());
        killTimes.removeIf(time -> now - time > killerWindowMs);
        if (killTimes.size() >= maxKillsPerWindow) {
            stats.log("heart_farm_blocked", killerId, "rate_limit victim=" + victim.getName()
                    + " victimIdentity=" + PlayerIdentity.key(victimId));
            return false;
        }

        double killerHearts = getHearts(killer);
        double victimHearts = getHearts(victim);
        if (killerHearts >= maxHearts - EPS || victimHearts <= minHearts + EPS) {
            return false;
        }

        double stolen = Math.min(stealPerKill, victimHearts - minHearts);
        double gained = Math.min(stolen, maxHearts - killerHearts);
        if (gained <= EPS) {
            return false;
        }

        stats.addKill(killerId);
        setHearts(victim, victimHearts - stolen, "stolen by " + killer.getName());
        setHearts(killer, killerHearts + gained, "stole from " + victim.getName());
        lastGiftToVictim.put(victimId, now);
        killTimes.add(now);
        stats.log("heart_steal", killerId, "victimIdentity=" + PlayerIdentity.key(victimId)
                + " stolen=" + stolen + " gained=" + gained);
        return true;
    }

    public void recordAttack(Player attacker, Player victim) {
        if (attacker == null || victim == null || attacker.getUniqueId().equals(victim.getUniqueId())) {
            return;
        }
        UUID attackerId = attacker.getUniqueId();
        UUID victimId = victim.getUniqueId();
        if (PlayerIdentity.of(attackerId).type() == PlayerIdentity.Type.UNKNOWN
                || PlayerIdentity.of(victimId).type() == PlayerIdentity.Type.UNKNOWN) {
            return;
        }
        lastAttacker.put(victimId, new Attack(attackerId, System.currentTimeMillis()));
    }

    public Player getCreditedKiller(Player victim) {
        Attack attack = lastAttacker.get(victim.getUniqueId());
        if (attack == null || System.currentTimeMillis() - attack.time > killerCreditMs) {
            return null;
        }
        Player player = Bukkit.getPlayer(attack.killer());
        return player != null && !player.equals(victim) ? player : null;
    }

    private void applyHealth(Player player, double hearts) {
        double healthPoints = Math.max(1.0, hearts * 2.0);
        AttributeInstance attribute = player.getAttribute(Attribute.MAX_HEALTH);
        if (attribute != null) {
            attribute.setBaseValue(healthPoints);
        }
        if (!player.isDead()) {
            player.setHealth(Math.min(Math.max(1.0, player.getHealth()), healthPoints));
        }
    }

    private record Attack(UUID killer, long time) {}
}
