package com.xanderland.br.stats;

import com.xanderland.br.api.PlayerIdentity;
import com.xanderland.br.api.PlayerRecord;
import com.xanderland.br.api.StatsService;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/** Main-thread cache with a dedicated single-threaded SQLite writer. */
public final class StatsServiceImpl implements StatsService {
    private final BattleRoyaleStatsPlugin plugin;
    private final SQLiteDatabase database;
    private final ExecutorService executor;
    private final ConcurrentHashMap<UUID, PlayerRecord> cache = new ConcurrentHashMap<>();
    private final Set<CompletableFuture<Void>> pending = ConcurrentHashMap.newKeySet();
    private volatile boolean shuttingDown;

    public StatsServiceImpl(BattleRoyaleStatsPlugin plugin, SQLiteDatabase database) {
        this.plugin = plugin;
        this.database = database;
        this.executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "br-stats-db");
            thread.setDaemon(false);
            return thread;
        });
    }

    public void seed(java.util.Map<UUID, PlayerRecord> records) {
        cache.clear();
        cache.putAll(records);
    }

    @Override
    public PlayerRecord get(UUID uuid) {
        PlayerIdentity.validate(uuid);
        return cache.computeIfAbsent(uuid,
                id -> new PlayerRecord(id, "Unknown", plugin.getConfig().getDouble("defaults.hearts", 10), 0, 0, 0, 0));
    }

    @Override
    public PlayerIdentity.Identity identity(UUID uuid) {
        return PlayerIdentity.of(uuid);
    }

    @Override
    public List<PlayerRecord> findByName(String name) {
        if (name == null || name.isBlank()) {
            return List.of();
        }
        List<PlayerRecord> matches = new ArrayList<>();
        cache.values().forEach(record -> {
            if (name.equalsIgnoreCase(record.getName())) {
                matches.add(record.copy());
            }
        });
        return matches;
    }

    @Override
    public PlayerRecord get(UUID uuid, String name) {
        PlayerRecord record = get(uuid);
        if (name != null && !name.isBlank() && !name.equals(record.getName())) {
            record.setName(name);
            save(uuid);
        }
        return record;
    }

    private void mutate(UUID uuid, java.util.function.Consumer<PlayerRecord> mutation) {
        PlayerRecord record = get(uuid);
        synchronized (record) {
            mutation.accept(record);
        }
        save(uuid);
    }

    private void queue(SqlTask work) {
        if (shuttingDown) {
            return;
        }
        CompletableFuture<Void> future = CompletableFuture.runAsync(() -> {
            try {
                work.run();
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Battle Royale stats write failed", e);
            }
        }, executor);
        pending.add(future);
        future.whenComplete((ignored, error) -> {
            pending.remove(future);
            if (error != null) {
                plugin.getLogger().log(Level.WARNING, "Battle Royale stats task failed", error);
            }
        });
    }

    @Override
    public void updateName(UUID uuid, String name) {
        get(uuid, name);
    }

    @Override
    public void setHearts(UUID uuid, double hearts) {
        mutate(uuid, record -> record.setHearts(hearts));
    }

    @Override
    public void addKill(UUID uuid) { mutate(uuid, PlayerRecord::addKill); }

    @Override
    public void addDeath(UUID uuid) { mutate(uuid, PlayerRecord::addDeath); }

    @Override
    public void addWin(UUID uuid) { mutate(uuid, PlayerRecord::addWin); }

    @Override
    public void addMatch(UUID uuid) { mutate(uuid, PlayerRecord::addMatch); }

    @Override
    public void resetMatch(UUID uuid, double startHearts) {
        mutate(uuid, record -> record.resetForMatch(startHearts));
    }

    @Override
    public void save(UUID uuid) {
        PlayerRecord snapshot = get(uuid).copy();
        queue(() -> database.upsert(snapshot));
    }

    @Override
    public void log(String type, UUID uuid, String detail) {
        if (PlayerIdentity.of(uuid).type() == PlayerIdentity.Type.UNKNOWN) {
            plugin.getLogger().warning("Dropping stats event with an unknown player identity: " + type);
            return;
        }
        String safeType = type == null ? "unknown" : type;
        String safeDetail = detail == null ? "" : detail + " identity=" + PlayerIdentity.key(uuid);
        queue(() -> database.logEvent(safeType, uuid, safeDetail));
    }

    @Override
    public void flush() {
        CompletableFuture<?>[] futures = pending.toArray(CompletableFuture[]::new);
        if (futures.length > 0) {
            CompletableFuture.allOf(futures).join();
        }
    }

    public void shutdown() {
        shuttingDown = true;
        flush();
        executor.shutdown();
        try {
            if (!executor.awaitTermination(15, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                executor.awaitTermination(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public List<PlayerRecord> topKills(int limit) {
        List<PlayerRecord> sorted = new ArrayList<>();
        cache.values().forEach(record -> sorted.add(record.copy()));
        sorted.sort(Comparator.comparingInt(PlayerRecord::getKills).reversed()
                .thenComparing(Comparator.comparingInt(PlayerRecord::getWins).reversed()));
        return sorted.subList(0, Math.min(Math.max(0, limit), sorted.size()));
    }

    @FunctionalInterface
    private interface SqlTask {
        void run() throws SQLException;
    }
}
