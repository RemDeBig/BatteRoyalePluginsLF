package com.xanderland.br.api;

import java.util.Locale;
import java.util.UUID;

/**
 * Stable identity policy for the custom Battle Royale plugins.
 *
 * The server runs with {@code online-mode=false}. Java players therefore receive the
 * deterministic offline UUID derived from their name, while Floodgate players receive
 * {@code new UUID(0, xuid)} derived from the signed Bedrock XUID. Both are stable for a
 * returning player, but they are different identifiers and must never be conflated.
 * Player names are display data only and are never used as a database key.
 */
public final class PlayerIdentity {
    public enum Type {
        JAVA_OFFLINE,
        FLOODGATE_BEDROCK,
        UNKNOWN
    }

    public record Identity(UUID uuid, Type type, String source) {
    }

    private PlayerIdentity() {
    }

    /**
     * Classifies a Bukkit UUID without requiring Floodgate classes on the classpath.
     * Floodgate's Bedford UUID has a zero most-significant bits word (the XUID is the
     * least-significant word); a name-derived offline UUID always has version/variant
     * bits set in the most-significant word.
     */
    public static Identity of(UUID uuid) {
        if (uuid == null) {
            return new Identity(null, Type.UNKNOWN, "null");
        }
        long most = uuid.getMostSignificantBits();
        long least = uuid.getLeastSignificantBits();
        if (most == 0L && least != 0L) {
            return new Identity(uuid, Type.FLOODGATE_BEDROCK, "floodgate-xuid");
        }
        if (most == 0L && least == 0L) {
            return new Identity(uuid, Type.UNKNOWN, "nil-uuid");
        }
        return new Identity(uuid, Type.JAVA_OFFLINE, "bukkit-offline-uuid");
    }

    public static boolean isFloodgate(UUID uuid) {
        return of(uuid).type() == Type.FLOODGATE_BEDROCK;
    }

    /** Stable, human-readable key including the identity type. Never derived from a name. */
    public static String key(UUID uuid) {
        Identity identity = of(uuid);
        return identity.type().name().toLowerCase(Locale.ROOT) + ":" + identity.uuid();
    }

    public static void validate(UUID uuid) {
        if (of(uuid).type() == Type.UNKNOWN) {
            throw new IllegalArgumentException("Refusing unknown player identity: " + uuid);
        }
    }
}
