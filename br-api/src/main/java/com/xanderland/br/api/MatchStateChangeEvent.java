package com.xanderland.br.api;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

public final class MatchStateChangeEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();

    private final MatchState previous;
    private final MatchState current;

    public MatchStateChangeEvent(MatchState previous, MatchState current) {
        this.previous = previous;
        this.current = current;
    }

    public MatchState getPrevious() { return previous; }
    public MatchState getCurrent() { return current; }

    @Override
    public HandlerList getHandlers() { return HANDLERS; }

    public static HandlerList getHandlerList() { return HANDLERS; }
}
