package com.xanderland.br.core;

/** One configured border shrink step. */
public record BorderPhase(int afterSeconds, double size, int shrinkSeconds, int pauseSeconds) {}
