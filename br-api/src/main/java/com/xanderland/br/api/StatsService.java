package com.xanderland.br.api;

import java.util.List;
import java.util.UUID;

/** Async-backed persistent statistics service. */
public interface StatsService {
    PlayerRecord get(UUID uuid);
    PlayerRecord get(UUID uuid, String name);

    /** Stable identity classification for a Bukkit UUID (Java offline vs Floodgate). */
    PlayerIdentity.Identity identity(UUID uuid);

    /** All cached records matching a display name; names are never unique database keys. */
    List<PlayerRecord> findByName(String name);

    void updateName(UUID uuid, String name);
    void setHearts(UUID uuid, double hearts);
    void addKill(UUID uuid);
    void addDeath(UUID uuid);
    void addWin(UUID uuid);
    void addMatch(UUID uuid);
    void resetMatch(UUID uuid, double startHearts);

    /** Queues an asynchronous write. */
    void save(UUID uuid);
    /** Logs a structured event asynchronously. */
    void log(String type, UUID uuid, String detail);

    /** Waits for all queued writes to finish. Called on disable. */
    void flush();

    List<PlayerRecord> topKills(int limit);
}
