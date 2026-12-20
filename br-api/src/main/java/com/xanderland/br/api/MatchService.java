package com.xanderland.br.api;

import org.bukkit.Location;
import org.bukkit.entity.Player;

/** Match lifecycle service implemented by BattleRoyaleCore. */
public interface MatchService {
    MatchState getState();
    int aliveCount();
    boolean isInMatch(Player player);
    boolean isInMatch(java.util.UUID uuid);
    boolean isSpectator(java.util.UUID uuid);

    /** Whether player-versus-player damage is currently allowed. */
    default boolean isPvpEnabled() { return false; }

    /** Whether the preparation grace period is active. */
    default boolean isGraceActive() { return false; }

    /** Seconds left in the grace period. */
    default int getGraceRemainingSeconds() { return 0; }

    void eliminate(Player player, String reason);
    void forceStart();
    void resetNow();

    Location lobbySpawn();
    Location nextSpawn(Player player);
}
