package com.xanderland.br.core;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

/**
 * State-driven world border controller.
 *
 * One configured phase is active at a time. Phase offsets are measured from the moment PvP
 * starts (after the grace period); optional pause-seconds hold at the reached size before the
 * next shrink. A phase starts from the border's actual current size so changeSize() interpolates
 * smoothly; only a genuinely missed schedule snaps ahead to the configured target.
 */
public final class BorderController {
    private record ActiveShrink(int index, BorderPhase phase, double fromSize, double targetSize,
                                long endsAt) {}

    private final JavaPlugin plugin;
    private final double initialSize;
    private final double finalSize;
    private final double centerX;
    private final double centerZ;
    private final double damage;
    private final double damageBuffer;
    private final int warningDistance;
    private final int warningTimeSeconds;
    private final List<BorderPhase> phases;

    private WorldBorder border;
    private String worldName = "unassigned";
    private int nextPhase;
    private int completed;
    private ActiveShrink active;
    private long phaseGateAt;
    private long pvpStartedAt;
    private boolean pvpActive;

    public BorderController(JavaPlugin plugin, double initialSize, double finalSize,
                            double centerX, double centerZ, double damage, double damageBuffer,
                            int warningDistance, int warningTimeSeconds, List<BorderPhase> phases) {
        this.plugin = plugin;
        this.initialSize = initialSize;
        this.finalSize = finalSize;
        this.centerX = centerX;
        this.centerZ = centerZ;
        this.damage = damage;
        this.damageBuffer = damageBuffer;
        this.warningDistance = warningDistance;
        this.warningTimeSeconds = warningTimeSeconds;
        this.phases = List.copyOf(phases);
    }

    public void attach(World world) {
        this.border = world.getWorldBorder();
        this.worldName = world.getName();
        plugin.getLogger().info("[BR-Border] attached to world=" + worldName
                + " center=" + centerX + "," + centerZ
                + " initial=" + initialSize + " final=" + finalSize
                + " phases=" + phases.size()
                + " damage=" + damage + " buffer=" + damageBuffer);
        reset();
    }

    /** Returns the border to the lobby state with damage disabled. */
    public void reset() {
        active = null;
        nextPhase = 0;
        completed = 0;
        phaseGateAt = 0L;
        pvpActive = false;
        configure(initialSize, 0.0);
    }

    /** Called once when the match starts. */
    public void startMatch() {
        reset();
    }

    /** Called once when the grace period ends. */
    public void enablePvp(long now) {
        pvpActive = true;
        pvpStartedAt = now;
        phaseGateAt = now;
        configure(currentSize(), damage);
        plugin.getLogger().info("[BR-Border] PvP phase started; border damage=" + damage
                + " buffer=" + damageBuffer + " in world=" + worldName);
    }

    public void setManualSize(double size) {
        active = null;
        configure(size, pvpActive ? damage : 0.0);
        Bukkit.broadcastMessage("§6[BR] §fBorder set to " + (int) Math.round(size)
                + "x" + (int) Math.round(size));
    }

    public void tick(long now) {
        if (border == null || !pvpActive) {
            return;
        }
        if (active != null) {
            if (now < active.endsAt()) {
                return;
            }
            // Snap to the exact configured size so interpolation rounding never accumulates.
            border.setSize(Math.max(1.0, Math.min(active.targetSize(), border.getMaxSize())));
            completed++;
            int finishedPause = active.phase().pauseSeconds();
            plugin.getLogger().info(String.format(
                    "[BR-Border] phase %d/%d complete in world=%s size=%.0f pause=%ds",
                    active.index() + 1, phases.size(), worldName, active.targetSize(), finishedPause));
            Bukkit.broadcastMessage(String.format("§6[BR] §fBorder reached %dx%d",
                    (int) Math.round(active.targetSize()), (int) Math.round(active.targetSize())));
            active = null;
            nextPhase++;
            phaseGateAt = now + Math.max(0, finishedPause) * 1000L;
            return;
        }
        if (nextPhase >= phases.size()) {
            return;
        }
        if (now < phaseGateAt) {
            return;
        }

        BorderPhase phase = phases.get(nextPhase);
        long scheduledAt = pvpStartedAt + phase.afterSeconds() * 1000L;
        if (now < scheduledAt) {
            return;
        }

        // A phase must start from the border's real current size, otherwise setSize()
        // consumes the whole delta and changeSize() has nothing left to interpolate.
        // Only a genuinely missed schedule (late tick) snaps ahead so delays cannot cascade.
        double current = currentSize();
        double from = now > scheduledAt + 2000L ? Math.min(current, phase.size()) : current;
        border.setSize(Math.max(1.0, from));
        double target = Math.max(1.0, Math.min(phase.size(), border.getMaxSize()));
        long ticks = Math.max(20L, phase.shrinkSeconds() * 20L);
        border.changeSize(target, ticks);
        active = new ActiveShrink(nextPhase, phase, from, target, now + ticks * 50L);
        plugin.getLogger().info(String.format(
                "[BR-Border] phase %d/%d in world=%s center=%.1f,%.1f %.0f -> %.0f over %ds",
                nextPhase + 1, phases.size(), worldName, centerX, centerZ,
                from, target, phase.shrinkSeconds()));
        Bukkit.broadcastMessage(String.format(
                "§6[BR] §fBorder shrinking to %dx%d over %ds",
                (int) Math.round(target), (int) Math.round(target), phase.shrinkSeconds()));
    }

    private int activePause(int completedIndex) {
        if (completedIndex < 0 || completedIndex >= phases.size()) {
            return 0;
        }
        return phases.get(completedIndex).pauseSeconds();
    }

    private void configure(double size, double amount) {
        if (border == null) {
            return;
        }
        border.setCenter(centerX, centerZ);
        border.setSize(Math.max(1.0, Math.min(size, border.getMaxSize())));
        border.setDamageAmount(Math.max(0.0, amount));
        border.setDamageBuffer(Math.max(0.0, damageBuffer));
        border.setWarningDistance(Math.max(0, warningDistance));
        border.setWarningTimeTicks(Math.max(0, warningTimeSeconds * 20));
    }

    public double currentSize() {
        return border == null ? initialSize : border.getSize();
    }

    public double targetSize() {
        if (active != null) {
            return active.targetSize();
        }
        if (nextPhase < phases.size()) {
            return phases.get(nextPhase).size();
        }
        return finalSize;
    }

    public String status(long now) {
        if (border == null) {
            return "unattached";
        }
        if (!pvpActive) {
            return "idle " + (int) Math.round(currentSize()) + "x" + (int) Math.round(currentSize());
        }
        if (active != null) {
            long remaining = Math.max(0L, (active.endsAt() - now) / 1000L);
            return String.format("shrinking %d/%d %.0f -> %.0f (%ds left)",
                    active.index() + 1, phases.size(), active.fromSize(), active.targetSize(), remaining);
        }
        if (nextPhase >= phases.size()) {
            return "final " + (int) Math.round(currentSize()) + "x" + (int) Math.round(currentSize());
        }
        long gate = Math.max(phaseGateAt,
                pvpStartedAt + phases.get(nextPhase).afterSeconds() * 1000L);
        long wait = Math.max(0L, (gate - now) / 1000L);
        return String.format("waiting %ds -> phase %d/%d", wait, nextPhase + 1, phases.size());
    }

    public int phaseNumber() {
        if (active != null) {
            return active.index() + 1;
        }
        return Math.min(completed + 1, phases.size());
    }

    public int phaseCount() {
        return phases.size();
    }

    public boolean isFinalReached() {
        return pvpActive && active == null && nextPhase >= phases.size()
                && Math.abs(currentSize() - finalSize) < 0.01;
    }

    public String worldName() {
        return worldName;
    }

    public double damageAmount() {
        return damage;
    }

    public double damageBuffer() {
        return damageBuffer;
    }

    public double centerX() {
        return centerX;
    }

    public double centerZ() {
        return centerZ;
    }

    public List<BorderPhase> phases() {
        return phases;
    }
}
