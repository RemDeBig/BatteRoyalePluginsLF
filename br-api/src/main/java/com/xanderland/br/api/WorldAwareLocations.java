package com.xanderland.br.api;

import org.bukkit.Location;
import org.bukkit.World;

/**
 * World-aware location comparisons shared by the custom Battle Royale plugins.
 *
 * Bukkit's {@code Location#distance(Location)} and {@code distanceSquared(Location)}
 * throw {@link IllegalArgumentException} when the two locations belong to different
 * worlds. Every spawn-distance check must therefore verify that both locations are
 * non-null and refer to the same world before measuring any distance.
 */
public final class WorldAwareLocations {
    private static long skippedCrossWorld = 0;
    private static long skippedInvalid = 0;

    private WorldAwareLocations() {
    }

    /** True only when both locations exist, both have worlds, and those worlds are the same. */
    public static boolean sameWorld(Location a, Location b) {
        if (a == null || b == null) {
            return false;
        }
        World worldA = a.getWorld();
        World worldB = b.getWorld();
        return worldA != null && worldB != null && worldA.equals(worldB);
    }

    /**
     * Squared distance, or {@link Double#NaN} when a comparison is not meaningful.
     * NaN is used instead of zero so callers can never mistake an invalid comparison
     * for "very close" (which would silently reject every spawn candidate).
     */
    public static double safeDistanceSquared(Location a, Location b) {
        if (a == null || b == null) {
            skippedInvalid++;
            return Double.NaN;
        }
        if (!sameWorld(a, b)) {
            skippedCrossWorld++;
            return Double.NaN;
        }
        return a.distanceSquared(b);
    }

    /** True when two locations are in the same world and strictly closer than {@code radius}. */
    public static boolean within(Location a, Location b, double radius) {
        double squared = safeDistanceSquared(a, b);
        return !Double.isNaN(squared) && squared < radius * radius;
    }

    /** True when a location can safely be used as a respawn/teleport target. */
    public static boolean usable(Location location) {
        return location != null && location.getWorld() != null
                && !Double.isNaN(location.getX()) && !Double.isNaN(location.getY())
                && !Double.isNaN(location.getZ());
    }

    public static long skippedCrossWorld() {
        return skippedCrossWorld;
    }

    public static long skippedInvalid() {
        return skippedInvalid;
    }

    public static void resetCounters() {
        skippedCrossWorld = 0;
        skippedInvalid = 0;
    }
}
