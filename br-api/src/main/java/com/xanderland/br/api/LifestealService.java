package com.xanderland.br.api;

import org.bukkit.entity.Player;

/** Heart/lifesteal service used by the match and stats plugins. */
public interface LifestealService {
    double getStartHearts();
    double getMinHearts();
    double getMaxHearts();
    double getHearts(Player player);
    boolean setHearts(Player player, double hearts, String reason);
    boolean addHearts(Player player, double delta, String reason);
    void resetForMatch(Player player);
    boolean isEliminated(Player player);
    boolean isEliminated(java.util.UUID uuid);
    void markEliminated(java.util.UUID uuid);
    String formatHearts(Player player);

    /**
     * Applies one PvP steal. Returns true when the transfer was actually applied.
     * Rejects self-kills, duplicate victim farming and over-cap hearts.
     */
    boolean transferOnPlayerKill(Player killer, Player victim);
}
