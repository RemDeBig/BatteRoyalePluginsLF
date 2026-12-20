package com.xanderland.br.api;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class PlayerEliminatedEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final String reason;

    public PlayerEliminatedEvent(Player player, String reason) {
        this.player = player;
        this.reason = reason == null ? "eliminated" : reason;
    }

    public Player getPlayer() { return player; }
    public String getReason() { return reason; }

    @Override
    public HandlerList getHandlers() { return HANDLERS; }

    public static HandlerList getHandlerList() { return HANDLERS; }
}
