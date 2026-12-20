package com.xanderland.br.api;

import java.util.UUID;

/** Mutable, thread-safe cached player statistics record. Contains no Bukkit types. */
public final class PlayerRecord {
    private final UUID uuid;
    private volatile String name;
    private volatile double hearts;
    private volatile int kills;
    private volatile int deaths;
    private volatile int wins;
    private volatile int matches;

    public PlayerRecord(UUID uuid, String name, double hearts, int kills, int deaths, int wins, int matches) {
        this.uuid = uuid;
        this.name = name == null ? "Unknown" : name;
        this.hearts = hearts;
        this.kills = kills;
        this.deaths = deaths;
        this.wins = wins;
        this.matches = matches;
    }

    public UUID getUuid() { return uuid; }
    public String getName() { return name; }
    public double getHearts() { return hearts; }
    public int getKills() { return kills; }
    public int getDeaths() { return deaths; }
    public int getWins() { return wins; }
    public int getMatches() { return matches; }

    public synchronized void setName(String name) { this.name = name; }
    public synchronized void setHearts(double hearts) { this.hearts = hearts; }

    public synchronized void addKill() { this.kills++; }
    public synchronized void addDeath() { this.deaths++; }
    public synchronized void addWin() { this.wins++; }
    public synchronized void addMatch() { this.matches++; }

    public synchronized void resetForMatch(double hearts) {
        this.hearts = hearts;
        this.matches++;
    }

    public synchronized PlayerRecord copy() {
        return new PlayerRecord(uuid, name, hearts, kills, deaths, wins, matches);
    }
}
