package com.xanderland.br.core;

import org.bukkit.Location;
import org.bukkit.HeightMap;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;
import org.bukkit.Material;

import java.util.List;
import java.util.Random;

/** Deterministic flat arena generator: no caves, no vanilla structures, fast generation. */
public final class ArenaChunkGenerator extends ChunkGenerator {
    private static int groundLevel(WorldInfo info) {
        // Overworld sea level is minHeight + 127; put the arena floor one block above it.
        return Math.min(info.getMaxHeight() - 10, info.getMinHeight() + 128);
    }

    private static int groundLevel(World world) {
        return Math.min(world.getMaxHeight() - 10, world.getMinHeight() + 128);
    }

    @Override
    public void generateNoise(WorldInfo info, Random random, int chunkX, int chunkZ, ChunkData data) {
        int min = data.getMinHeight();
        int ground = groundLevel(info);
        data.setRegion(0, 0, 16, 16, min, ground - 1, Material.STONE);
        data.setRegion(0, 0, 16, 16, ground, ground, Material.GRASS_BLOCK);
        data.setRegion(0, 0, 16, 16, ground + 1, data.getMaxHeight(), Material.AIR);
    }

    @Override
    public boolean shouldGenerateNoise() { return true; }

    @Override
    public boolean shouldGenerateNoise(WorldInfo info, Random random, int chunkX, int chunkZ) { return true; }

    @Override
    public boolean shouldGenerateSurface() { return false; }

    @Override
    public boolean shouldGenerateSurface(WorldInfo info, Random random, int chunkX, int chunkZ) { return false; }

    @Override
    public boolean shouldGenerateBedrock() { return false; }

    @Override
    public boolean shouldGenerateCaves() { return false; }

    @Override
    public boolean shouldGenerateDecorations() { return false; }

    @Override
    public boolean shouldGenerateDecorations(WorldInfo info, Random random, int chunkX, int chunkZ) { return false; }

    @Override
    public boolean shouldGenerateMobs() { return false; }

    @Override
    public boolean shouldGenerateStructures() { return false; }

    @Override
    public int getBaseHeight(WorldInfo info, Random random, int x, int z, HeightMap heightMap) {
        return groundLevel(info) + 1;
    }

    @Override
    public BiomeProvider getDefaultBiomeProvider(WorldInfo info) {
        return new BiomeProvider() {
            @Override
            public Biome getBiome(WorldInfo world, int x, int y, int z) {
                return Biome.PLAINS;
            }

            @Override
            public List<Biome> getBiomes(WorldInfo world) {
                return List.of(Biome.PLAINS);
            }
        };
    }

    @Override
    public boolean canSpawn(World world, int x, int z) {
        return true;
    }

    @Override
    public Location getFixedSpawnLocation(World world, Random random) {
        return new Location(world, 0.5, groundLevel(world) + 1, 0.5);
    }

    @Override
    public boolean isParallelCapable() { return true; }
}
