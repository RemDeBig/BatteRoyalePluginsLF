package com.xanderland.br.core;

import com.xanderland.br.api.BRAPI;
import com.xanderland.br.api.LifestealService;
import com.xanderland.br.api.MatchService;
import com.xanderland.br.api.MatchState;
import com.xanderland.br.api.MatchStateChangeEvent;
import com.xanderland.br.api.PlayerEliminatedEvent;
import com.xanderland.br.api.StatsService;
import com.xanderland.br.api.WorldAwareLocations;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Owns the lobby -> countdown -> grace -> PvP -> winner -> reset lifecycle. */
public final class MatchManager implements MatchService {
    private static final double SPAWN_BORDER_MARGIN = 2.0;

    private final BattleRoyaleCorePlugin plugin;
    private final StatsService stats;
    private final LifestealService lifesteal;
    private final ArenaBuilder arenaBuilder;
    private final BorderController border;

    private final Set<UUID> alive = ConcurrentHashMap.newKeySet();
    private final Set<UUID> spectators = ConcurrentHashMap.newKeySet();
    private final Set<Integer> warnedGraceWarnings = ConcurrentHashMap.newKeySet();
    private final List<Integer> graceWarnings;
    private final List<Location> usedSpawns = new ArrayList<>();
    private final Random random = new Random();

    private final int minPlayers;
    private final int maxPlayers;
    private final int countdownSeconds;
    private final int timeLimitSeconds;
    private final int resetDelaySeconds;
    private final double lobbyRadius;
    private final int spawnMinDistance;
    private final int spawnMaxDistance;
    private final int spawnSeparation;
    private final int structureCount;
    private final int structureMinDistance;
    private final int structureMaxDistance;
    private final double initialBorderSize;
    private final double finalBorderSize;
    private final double borderDamage;
    private final double borderDamageBuffer;
    private final double borderCenterX;
    private final double borderCenterZ;
    private final int warningDistance;
    private final int warningTimeSeconds;
    private final int borderTailSeconds;
    private int graceSeconds;

    private World lobbyWorld;
    private World arenaWorld;
    private Location lobbySpawn;
    private BossBar bossBar;
    private BukkitTask task;

    private MatchState state = MatchState.LOBBY;
    private int countdown;
    private int elapsed;
    private int resetCountdown;
    private int graceRemaining;
    private boolean graceActive;
    private boolean pvpEnabled;

    public MatchManager(BattleRoyaleCorePlugin plugin, StatsService stats, LifestealService lifesteal) {
        this.plugin = plugin;
        this.stats = stats;
        this.lifesteal = lifesteal;
        this.arenaBuilder = new ArenaBuilder(plugin);

        this.minPlayers = Math.max(1, plugin.getConfig().getInt("match.min-players", 2));
        this.maxPlayers = Math.max(minPlayers, Math.min(30, plugin.getConfig().getInt("match.max-players", 30)));
        this.countdownSeconds = Math.max(5, plugin.getConfig().getInt("match.countdown-seconds", 30));
        this.resetDelaySeconds = Math.max(1, plugin.getConfig().getInt("match.reset-delay-seconds", 15));
        this.lobbyRadius = Math.max(10, plugin.getConfig().getDouble("match.lobby-radius", 40));
        this.spawnMinDistance = Math.max(5, plugin.getConfig().getInt("match.spawn-min-distance", 30));
        this.spawnMaxDistance = Math.max(spawnMinDistance + 10, plugin.getConfig().getInt("match.spawn-max-distance", 220));
        this.spawnSeparation = Math.max(5, plugin.getConfig().getInt("match.spawn-separation", 25));
        this.structureCount = Math.max(0, plugin.getConfig().getInt("structures.count", 45));
        this.structureMinDistance = Math.max(5, plugin.getConfig().getInt("structures.min-distance-from-center", 35));
        this.structureMaxDistance = Math.max(structureMinDistance + 10, plugin.getConfig().getInt("structures.max-distance-from-center", 220));

        this.initialBorderSize = Math.max(10, plugin.getConfig().getDouble("border.initial-size", 500));
        this.finalBorderSize = Math.max(2, plugin.getConfig().getDouble("border.final-size", 10));
        this.borderDamage = Math.max(0, plugin.getConfig().getDouble("border.damage-per-second", 0.5));
        this.borderDamageBuffer = Math.max(0, plugin.getConfig().getDouble("border.damage-buffer", 1.0));
        this.borderCenterX = plugin.getConfig().getDouble("border.center-x", 0.0);
        this.borderCenterZ = plugin.getConfig().getDouble("border.center-z", 0.0);
        this.warningDistance = Math.max(0, plugin.getConfig().getInt("border.warning-distance", 40));
        this.warningTimeSeconds = Math.max(0, plugin.getConfig().getInt("border.warning-time-seconds", 20));

        this.graceSeconds = loadGraceSeconds();
        this.graceWarnings = loadGraceWarnings();
        List<BorderPhase> phases = loadPhases();
        this.borderTailSeconds = phases.stream()
                .mapToInt(p -> p.afterSeconds() + p.shrinkSeconds() + p.pauseSeconds())
                .max()
                .orElse(0);
        this.timeLimitSeconds = Math.max(
                plugin.getConfig().getInt("match.time-limit-seconds", 2100),
                graceSeconds + borderTailSeconds + 120);

        this.border = new BorderController(plugin, initialBorderSize, finalBorderSize,
                borderCenterX, borderCenterZ, borderDamage, borderDamageBuffer,
                warningDistance, warningTimeSeconds, phases);
    }

    private int loadGraceSeconds() {
        if (!plugin.getConfig().getBoolean("grace.enabled", true)) {
            return 0;
        }
        return Math.max(0, plugin.getConfig().getInt("grace.seconds", 1200));
    }

    private List<Integer> loadGraceWarnings() {
        List<Integer> configured = plugin.getConfig().getIntegerList("grace.warning-seconds");
        List<Integer> result = new ArrayList<>();
        if (configured.isEmpty()) {
            result.add(600);
            result.add(300);
            result.add(120);
            result.add(60);
            result.add(30);
            result.add(10);
        } else {
            for (int seconds : configured) {
                if (seconds > 0 && seconds <= graceSeconds) {
                    result.add(seconds);
                }
            }
        }
        result.sort(Comparator.reverseOrder());
        return result;
    }

    private List<BorderPhase> loadPhases() {
        List<BorderPhase> loaded = new ArrayList<>();
        for (Map<?, ?> raw : plugin.getConfig().getMapList("border.phases")) {
            int after = Math.max(0, asInt(raw.get("after-seconds"), 0));
            int shrink = Math.max(1, asInt(raw.get("shrink-seconds"), 60));
            int pause = Math.max(0, asInt(raw.get("pause-seconds"), 0));
            loaded.add(new BorderPhase(after, asDouble(raw.get("size"), initialBorderSize), shrink, pause));
        }
        if (loaded.isEmpty()) {
            loaded.add(new BorderPhase(0, 400, 120, 30));
            loaded.add(new BorderPhase(150, 300, 120, 30));
            loaded.add(new BorderPhase(300, 200, 120, 30));
            loaded.add(new BorderPhase(450, 120, 120, 30));
            loaded.add(new BorderPhase(600, 60, 120, 20));
            loaded.add(new BorderPhase(740, finalBorderSize, 60, 0));
        }
        loaded.sort(Comparator.comparingInt(BorderPhase::afterSeconds));

        List<BorderPhase> normalized = new ArrayList<>();
        double previousSize = initialBorderSize;
        for (BorderPhase phase : loaded) {
            double size = Math.max(finalBorderSize, Math.min(phase.size(), previousSize));
            normalized.add(new BorderPhase(phase.afterSeconds(), size, phase.shrinkSeconds(), phase.pauseSeconds()));
            previousSize = size;
        }
        BorderPhase last = normalized.get(normalized.size() - 1);
        if (Math.abs(last.size() - finalBorderSize) > 0.01) {
            plugin.getLogger().warning("[BR-Border] Last phase size " + last.size()
                    + " did not match final-size " + finalBorderSize + "; corrected.");
            normalized.set(normalized.size() - 1,
                    new BorderPhase(last.afterSeconds(), finalBorderSize, last.shrinkSeconds(), last.pauseSeconds()));
        }
        return normalized;
    }

    private static int asInt(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static double asDouble(Object value, double fallback) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value instanceof String text) {
            try {
                return Double.parseDouble(text.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    public void start() {
        setupWorlds();
        border.attach(arenaWorld);
        bossBar = Bukkit.createBossBar("§6Battle Royale", BarColor.YELLOW, BarStyle.SEGMENTED_10);
        bossBar.setVisible(true);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
        plugin.getLogger().info("Border phases loaded: " + border.phaseCount());
        plugin.getLogger().info("Grace period configured: " + graceSeconds
                + "s; warnings " + graceWarnings);
        if (graceSeconds <= 0) {
            plugin.getLogger().warning("Grace period is disabled; PvP will be enabled immediately on match start.");
        }
        plugin.getLogger().info("Battle Royale lifecycle started (" + state + ")");
    }

    public void shutdown() {
        if (task != null) {
            task.cancel();
        }
        if (bossBar != null) {
            bossBar.removeAll();
        }
        border.reset();
        arenaBuilder.clear();
    }

    private void setupWorlds() {
        String lobbyName = plugin.getConfig().getString("worlds.lobby", "arena");
        String arenaName = plugin.getConfig().getString("worlds.arena", "arena");

        arenaWorld = Bukkit.getWorld(arenaName);
        if (arenaWorld == null) {
            long seed = plugin.getConfig().getLong("worlds.arena-seed", 862017L);
            arenaWorld = new org.bukkit.WorldCreator(arenaName)
                    .seed(seed)
                    .generator(new ArenaChunkGenerator())
                    .createWorld();
        }
        if (arenaWorld == null) {
            throw new IllegalStateException("Could not create arena world '" + arenaName + "'");
        }

        lobbyWorld = Bukkit.getWorld(lobbyName);
        if (lobbyWorld == null) {
            lobbyWorld = new org.bukkit.WorldCreator(lobbyName).createWorld();
        }
        arenaWorld.setAutoSave(false);
        arenaWorld.setTime(6000L);
        arenaWorld.setStorm(false);
        arenaWorld.setPVP(false);
        arenaWorld.loadChunk(0, 0);

        ConfigurationSection lobby = plugin.getConfig().getConfigurationSection("match.lobby");
        double x = lobby == null ? 0.5 : lobby.getDouble("x", 0.5);
        double z = lobby == null ? 0.5 : lobby.getDouble("z", 0.5);
        lobbyWorld.loadChunk(((int) Math.floor(x)) >> 4, ((int) Math.floor(z)) >> 4);
        int spawnY = lobbyWorld.getHighestBlockAt((int) Math.floor(x), (int) Math.floor(z)).getY() + 1;
        spawnY = Math.max(lobbyWorld.getMinHeight(), spawnY);
        lobbySpawn = new Location(lobbyWorld, x, spawnY, z);
        lobbyWorld.setSpawnLocation(lobbySpawn);
    }

    public void setBorderSize(double size) {
        border.setManualSize(Math.max(finalBorderSize, Math.min(size, border.currentSize() * 4.0)));
    }

    public double getBorderSize() {
        return border.currentSize();
    }

    public String getBorderStatus() {
        return border.status(System.currentTimeMillis());
    }

    public int getBorderPhaseNumber() {
        return border.phaseNumber();
    }

    public int getBorderPhaseCount() {
        return border.phaseCount();
    }

    public BorderController getBorderController() {
        return border;
    }

    public ArenaBuilder getArenaBuilder() {
        return arenaBuilder;
    }

    public void reloadStructures() {
        arenaBuilder.reloadStructures();
    }

    public int getElapsed() { return elapsed; }

    private void tick() {
        switch (state) {
            case LOBBY -> {
                if (countEligiblePlayers() >= minPlayers) {
                    beginCountdown();
                }
            }
            case COUNTDOWN -> {
                if (countEligiblePlayers() < minPlayers) {
                    Bukkit.broadcastMessage("§c[BR] Countdown cancelled — not enough players.");
                    resetNow();
                    return;
                }
                countdown--;
                if (countdown <= 0) {
                    startMatch();
                }
            }
            case MATCH -> {
                elapsed++;
                if (graceActive) {
                    graceRemaining--;
                    checkGraceWarnings();
                    if (graceRemaining <= 0) {
                        endGrace();
                    }
                } else {
                    border.tick(System.currentTimeMillis());
                }
                if (alive.size() <= 1) {
                    Player winner = alive.stream().findFirst()
                            .map(Bukkit::getPlayer)
                            .orElse(null);
                    endMatch(winner);
                } else if (elapsed >= timeLimitSeconds) {
                    Bukkit.broadcastMessage("§c[BR] Time limit reached — no winner.");
                    endMatch(null);
                }
            }
            case ENDED -> {
                resetCountdown--;
                if (resetCountdown <= 0) {
                    resetNow();
                }
            }
        }
        updateHud();
    }

    private void checkGraceWarnings() {
        for (int warning : graceWarnings) {
            if (warnedGraceWarnings.contains(warning)) {
                continue;
            }
            if (graceRemaining <= warning) {
                warnedGraceWarnings.add(warning);
                Bukkit.broadcastMessage("§6[BR] §fGrace period ends in " + formatTime(graceRemaining)
                        + ". PvP is still disabled.");
            }
        }
    }

    private int countEligiblePlayers() {
        return (int) Bukkit.getOnlinePlayers().stream()
                .filter(player -> !lifesteal.isEliminated(player))
                .filter(player -> Bukkit.getPlayer(player.getUniqueId()) != null)
                .limit(maxPlayers)
                .count();
    }

    private void beginCountdown() {
        setState(MatchState.COUNTDOWN);
        countdown = countdownSeconds;
        alive.clear();
        spectators.clear();
        Bukkit.broadcastMessage("§6[BR] §fMatch starting in " + countdown + " seconds!");
    }

    private void startMatch() {
        if (state == MatchState.MATCH) {
            return;
        }
        setState(MatchState.MATCH);
        elapsed = 0;
        usedSpawns.clear();
        alive.clear();
        spectators.clear();
        warnedGraceWarnings.clear();
        graceRemaining = graceSeconds;
        graceActive = graceSeconds > 0;
        pvpEnabled = false;
        arenaWorld.setPVP(false);
        border.startMatch();

        arenaBuilder.placeStructures(arenaWorld, structureCount, structureMinDistance, structureMaxDistance);

        for (Player player : Bukkit.getOnlinePlayers()) {
            player.getInventory().clear();
            player.setGameMode(GameMode.SURVIVAL);
            lifesteal.resetForMatch(player);
            showPlayerToAll(player);
            Location spawn = nextSpawn(player);
            player.teleport(spawn);
            alive.add(player.getUniqueId());
        }

        Bukkit.broadcastMessage("§6[BR] §fMatch started — " + alive.size() + " players alive!");
        if (graceActive) {
            Bukkit.broadcastMessage("§6[BR] §fGrace period: " + formatTime(graceSeconds)
                    + ". Explore, gather and loot — PvP is disabled.");
        }
        stats.log("match_start", new UUID(0L, 0L), "players=" + alive.size());
        if (!graceActive) {
            endGrace();
        }
    }

    public void endGrace() {
        if (state != MatchState.MATCH || !graceActive) {
            return;
        }
        graceActive = false;
        graceRemaining = 0;
        warnedGraceWarnings.clear();
        pvpEnabled = true;
        arenaWorld.setPVP(true);
        border.enablePvp(System.currentTimeMillis());
        Bukkit.broadcastMessage("§c[BR] §fGrace period ended — PvP enabled. Border shrinking begins!");
        stats.log("grace_end", new UUID(0L, 0L), "elapsed=" + elapsed);
    }

    public void setGraceSeconds(int seconds) {
        int clamped = Math.max(30, Math.min(3600, seconds));
        this.graceSeconds = clamped;
        graceWarnings.removeIf(warning -> warning > clamped);
        plugin.getConfig().set("grace.enabled", true);
        plugin.getConfig().set("grace.seconds", clamped);
        plugin.saveConfig();
        if (state == MatchState.MATCH && graceActive) {
            graceRemaining = clamped;
            warnedGraceWarnings.clear();
            Bukkit.broadcastMessage("§6[BR] §fGrace period reset to " + formatTime(clamped) + ".");
        } else {
            Bukkit.broadcastMessage("§6[BR] §fGrace period set to " + formatTime(clamped)
                    + " for the next match.");
        }
    }

    @Override
    public MatchState getState() { return state; }

    @Override
    public int aliveCount() { return alive.size(); }

    @Override
    public boolean isInMatch(Player player) {
        return state == MatchState.MATCH && alive.contains(player.getUniqueId());
    }

    @Override
    public boolean isInMatch(UUID uuid) {
        return state == MatchState.MATCH && alive.contains(uuid);
    }

    @Override
    public boolean isSpectator(UUID uuid) { return spectators.contains(uuid); }

    @Override
    public boolean isPvpEnabled() {
        return state == MatchState.MATCH && pvpEnabled && !graceActive;
    }

    @Override
    public boolean isGraceActive() {
        return state == MatchState.MATCH && graceActive;
    }

    @Override
    public int getGraceRemainingSeconds() {
        return graceActive ? Math.max(0, graceRemaining) : 0;
    }

    public int getGraceConfiguredSeconds() {
        return graceSeconds;
    }

    public String getGraceStatus() {
        if (!isGraceActive()) {
            return "inactive (PvP " + (isPvpEnabled() ? "enabled" : "disabled") + ")";
        }
        return "active, " + formatTime(graceRemaining) + " remaining";
    }

    @Override
    public void eliminate(Player player, String reason) {
        if (state != MatchState.MATCH || !alive.remove(player.getUniqueId())) {
            return;
        }
        spectators.add(player.getUniqueId());
        lifesteal.markEliminated(player.getUniqueId());
        player.setGameMode(GameMode.SPECTATOR);
        player.getInventory().clear();
        player.teleport(lobbySpawn);
        hideSpectatorFromAlive(player);

        Bukkit.broadcastMessage("§c[BR] " + player.getName() + " eliminated"
                + (reason == null || reason.isBlank() ? "" : " (" + reason + ")")
                + ". Alive: " + alive.size());
        Bukkit.getPluginManager().callEvent(new PlayerEliminatedEvent(player, reason));
        stats.log("elimination", player.getUniqueId(), reason == null ? "" : reason);
        checkWinner();
    }

    public void handleQuit(Player player) {
        if (bossBar != null) {
            bossBar.removePlayer(player);
        }
        if (state == MatchState.MATCH && alive.remove(player.getUniqueId())) {
            Bukkit.broadcastMessage("§c[BR] " + player.getName() + " left the match. Alive: " + alive.size());
            checkWinner();
        }
        spectators.remove(player.getUniqueId());
    }

    public void handleJoin(Player player) {
        if (bossBar != null) {
            bossBar.addPlayer(player);
        }
        if (state != MatchState.MATCH) {
            player.setGameMode(GameMode.SURVIVAL);
            player.teleport(lobbySpawn);
            player.getInventory().clear();
            lifesteal.setHearts(player, lifesteal.getStartHearts(), "lobby join");
            showPlayerToAll(player);
        } else {
            player.setGameMode(GameMode.SPECTATOR);
            player.teleport(lobbySpawn);
            spectators.add(player.getUniqueId());
            hideSpectatorFromAlive(player);
        }
    }

    @Override
    public void forceStart() {
        if (state != MatchState.MATCH) {
            startMatch();
        }
    }

    public void stopMatch() {
        if (state == MatchState.MATCH || state == MatchState.COUNTDOWN) {
            Bukkit.broadcastMessage("§c[BR] Match stopped by administrator.");
            endMatch(null);
        }
    }

    private void checkWinner() {
        if (state != MatchState.MATCH || alive.size() > 1) {
            return;
        }
        Player winner = alive.stream().findFirst().map(Bukkit::getPlayer).orElse(null);
        endMatch(winner);
    }

    private void endMatch(Player winner) {
        if (state == MatchState.ENDED) {
            return;
        }
        if (winner != null) {
            stats.addWin(winner.getUniqueId());
            Bukkit.broadcastMessage("§a[BR] " + winner.getName() + " wins the match!");
        }
        setState(MatchState.ENDED);
        resetCountdown = resetDelaySeconds;
        graceActive = false;
        pvpEnabled = false;
        arenaWorld.setPVP(false);
        border.reset();
    }

    @Override
    public void resetNow() {
        setState(MatchState.LOBBY);
        alive.clear();
        spectators.clear();
        warnedGraceWarnings.clear();
        usedSpawns.clear();
        graceActive = false;
        graceRemaining = 0;
        pvpEnabled = false;
        arenaWorld.setPVP(false);
        border.reset();
        arenaBuilder.clear();
        for (Entity entity : arenaWorld.getEntities()) {
            if (!(entity instanceof Player)) {
                entity.remove();
            }
        }

        for (Player player : Bukkit.getOnlinePlayers()) {
            showPlayerToAll(player);
            player.setGameMode(GameMode.SURVIVAL);
            player.getInventory().clear();
            player.teleport(lobbySpawn);
            lifesteal.resetForMatch(player);
        }
        Bukkit.broadcastMessage("§6[BR] §fLobby reset complete.");
    }

    private void setState(MatchState next) {
        MatchState previous = state;
        state = next;
        Bukkit.getPluginManager().callEvent(new MatchStateChangeEvent(previous, next));
    }

    @Override
    public Location lobbySpawn() {
        return lobbySpawn == null ? new Location(Bukkit.getWorlds().get(0), 0.5, 70, 0.5) : lobbySpawn.clone();
    }

    @Override
    public Location nextSpawn(Player player) {
        if (arenaWorld == null) {
            plugin.getLogger().warning("Arena world is unavailable; using the lobby spawn as a safe respawn target.");
            return lobbySpawn();
        }
        WorldBorder worldBorder = arenaWorld.getWorldBorder();
        Location center = worldBorder.getCenter();
        double maxDistance = Math.max(0.0, worldBorder.getSize() / 2.0 - SPAWN_BORDER_MARGIN);
        double minDistance = Math.min(spawnMinDistance, maxDistance);
        double configuredMaxDistance = Math.min(spawnMaxDistance, maxDistance);
        for (int attempt = 0; attempt < 300; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double distance = minDistance + random.nextDouble()
                    * Math.max(0.0, configuredMaxDistance - minDistance);
            int x = (int) Math.round(center.getX() + Math.cos(angle) * distance);
            int z = (int) Math.round(center.getZ() + Math.sin(angle) * distance);
            Location candidate = safeSpawnAt(x, z);
            if (candidate == null || !insideCurrentBorder(candidate)) {
                continue;
            }
            if (isSpawnTooClose(candidate, player)) {
                continue;
            }
            usedSpawns.add(candidate.clone());
            return candidate;
        }

        Location safeFallback = null;
        double searchRadius = Math.max(0.0, worldBorder.getSize() / 2.0 - SPAWN_BORDER_MARGIN);
        for (double radius = 0.0; radius <= searchRadius; radius += 4.0) {
            int samples = radius == 0.0 ? 1 : 16;
            for (int sample = 0; sample < samples; sample++) {
                double angle = 2.0 * Math.PI * sample / samples;
                int x = (int) Math.round(center.getX() + Math.cos(angle) * radius);
                int z = (int) Math.round(center.getZ() + Math.sin(angle) * radius);
                Location candidate = safeSpawnAt(x, z);
                if (candidate == null || !insideCurrentBorder(candidate)) {
                    continue;
                }
                if (safeFallback == null) {
                    safeFallback = candidate;
                }
                if (!isSpawnTooClose(candidate, player)) {
                    usedSpawns.add(candidate.clone());
                    return candidate;
                }
            }
        }
        if (safeFallback != null) {
            plugin.getLogger().warning("No separated arena spawn was available; using a safe location inside the active border.");
            usedSpawns.add(safeFallback.clone());
            return safeFallback;
        }
        plugin.getLogger().warning("No safe arena spawn exists inside the active border; using the lobby spawn.");
        return lobbySpawn();
    }

    private Location safeSpawnAt(int x, int z) {
        int chunkX = x >> 4;
        int chunkZ = z >> 4;
        if (!arenaWorld.isChunkLoaded(chunkX, chunkZ)) {
            arenaWorld.loadChunk(chunkX, chunkZ);
        }
        int y = arenaWorld.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES).getY() + 1;
        if (y <= arenaWorld.getMinHeight() || y + 1 >= arenaWorld.getMaxHeight()) {
            return null;
        }
        Material below = arenaWorld.getBlockAt(x, y - 1, z).getType();
        Material standing = arenaWorld.getBlockAt(x, y, z).getType();
        Material above = arenaWorld.getBlockAt(x, y + 1, z).getType();
        if (!isSafeGround(below) || !standing.isAir() || !above.isAir()) {
            return null;
        }
        Location candidate = new Location(arenaWorld, x + 0.5, y, z + 0.5);
        return WorldAwareLocations.usable(candidate) ? candidate : null;
    }

    private boolean insideCurrentBorder(Location location) {
        if (location.getWorld() != arenaWorld) {
            return false;
        }
        WorldBorder worldBorder = arenaWorld.getWorldBorder();
        Location center = worldBorder.getCenter();
        double halfSize = worldBorder.getSize() / 2.0 - SPAWN_BORDER_MARGIN;
        return halfSize >= 0
                && location.getX() >= center.getX() - halfSize
                && location.getX() <= center.getX() + halfSize
                && location.getZ() >= center.getZ() - halfSize
                && location.getZ() <= center.getZ() + halfSize;
    }

    private static boolean isSafeGround(Material material) {
        boolean liquid = material == Material.WATER || material == Material.LAVA;
        return !material.isAir() && !liquid && switch (material) {
            case LAVA, FIRE, MAGMA_BLOCK, CACTUS, SWEET_BERRY_BUSH -> false;
            default -> true;
        };
    }

    private boolean isSpawnTooClose(Location candidate, Player ignored) {
        UUID ignoredId = ignored == null ? null : ignored.getUniqueId();
        List<Location> occupied = new ArrayList<>();
        for (UUID uuid : alive) {
            if (ignoredId != null && uuid.equals(ignoredId)) {
                continue;
            }
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && !player.isDead()) {
                Location location = player.getLocation();
                if (WorldAwareLocations.usable(location)) {
                    occupied.add(location);
                }
            }
        }
        return isSpawnTooClose(candidate, occupied);
    }

    /**
     * Package-visible test hook. All distance checks are world-aware: locations from a
     * different world (or with a null world/location) are skipped rather than compared.
     */
    boolean isSpawnTooClose(Location candidate, List<Location> occupied) {
        for (Location used : usedSpawns) {
            if (WorldAwareLocations.within(used, candidate, spawnSeparation)) {
                return true;
            }
        }
        for (Location location : occupied) {
            if (WorldAwareLocations.within(location, candidate, spawnSeparation)) {
                return true;
            }
        }
        return false;
    }

    private void showPlayerToAll(Player player) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            other.showPlayer(plugin, player);
            player.showPlayer(plugin, other);
        }
    }

    private void hideSpectatorFromAlive(Player spectator) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getUniqueId().equals(spectator.getUniqueId())) {
                continue;
            }
            if (!spectators.contains(player.getUniqueId())) {
                player.hidePlayer(plugin, spectator);
            }
            spectator.showPlayer(plugin, player);
        }
    }

    private void updateHud() {
        if (bossBar == null) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            bossBar.addPlayer(player);
        }
        double progress = 1.0;
        if (state == MatchState.MATCH) {
            progress = Math.max(0.0, 1.0 - (double) elapsed / timeLimitSeconds);
        } else if (state == MatchState.COUNTDOWN) {
            progress = Math.max(0.0, (double) countdown / countdownSeconds);
        } else if (state == MatchState.ENDED) {
            progress = Math.max(0.0, (double) resetCountdown / resetDelaySeconds);
        }
        bossBar.setProgress(progress);

        String phase = graceActive
                ? "Grace " + formatTime(graceRemaining)
                : (isPvpEnabled() ? "PvP" : "Safe");
        bossBar.setTitle(String.format("§6Battle Royale §7| %s §8| Alive %d §8| Border %.0f→%.0f (%d/%d)",
                phase, alive.size(), border.currentSize(), border.targetSize(),
                border.phaseNumber(), border.phaseCount()));

        String header = "§6§lXANDERLAND BATTLE ROYALE";
        for (Player player : Bukkit.getOnlinePlayers()) {
            var record = stats.get(player.getUniqueId(), player.getName());
            String footer = String.format("§7%s §8| §fAlive %d §8| §c%s §8| §7Kills %d §8| §6%s",
                    state, alive.size(), lifesteal.formatHearts(player), record.getKills(),
                    graceActive ? "Grace " + formatTime(graceRemaining) : "PvP");
            player.setPlayerListHeaderFooter(header, footer);
        }
    }

    private static String formatTime(int seconds) {
        int safe = Math.max(0, seconds);
        return String.format("%d:%02d", safe / 60, safe % 60);
    }
}
