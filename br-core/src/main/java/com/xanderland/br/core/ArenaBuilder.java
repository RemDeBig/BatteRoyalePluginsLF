package com.xanderland.br.core;

import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/** Places/clears randomized structures, resource nodes and loot chests. */
public final class ArenaBuilder {
    private record SavedBlock(Location location, BlockData original) {}
    private record ChestEntry(Location location, String forcedTier) {}
    private record WeightedItem(Material material, int weight, int min, int max) {}
    private record TemplateBlock(int x, int y, int z, BlockData data) {}
    private record CustomStructure(List<TemplateBlock> blocks, int radius, int height) {}

    private final JavaPlugin plugin;
    private final List<SavedBlock> changedBlocks = new ArrayList<>();
    private final List<ChestEntry> chests = new ArrayList<>();
    private final Set<String> managedKeys = new HashSet<>();
    private final Map<String, Integer> tierWeights = new LinkedHashMap<>();
    private final Map<String, List<WeightedItem>> pools = new LinkedHashMap<>();
    private final Map<String, Integer> structureWeights = new LinkedHashMap<>();
    private final Map<String, CustomStructure> customStructures = new LinkedHashMap<>();

    private static final Set<String> BUILT_IN_STRUCTURES = Set.of(
            "ruin", "watchtower", "campsite", "supply_depot", "village", "hidden_cache");
    private static final int TEMPLATE_MAX_VOLUME = 32_768;
    private static final int BORDER_MARGIN = 2;

    private final int commonItems;
    private final int uncommonItems;
    private final int rareItems;
    private final int chestsPerStructure;
    private final int structureSeparation;
    private final int treeClusters;
    private final int oreClusters;
    private final int farmClusters;

    public ArenaBuilder(JavaPlugin plugin) {
        this.plugin = plugin;
        tierWeights.put("common", Math.max(0, plugin.getConfig().getInt("loot.tiers.common", 60)));
        tierWeights.put("uncommon", Math.max(0, plugin.getConfig().getInt("loot.tiers.uncommon", 30)));
        tierWeights.put("rare", Math.max(0, plugin.getConfig().getInt("loot.tiers.rare", 10)));
        this.commonItems = Math.max(1, plugin.getConfig().getInt("loot.common-items", 4));
        this.uncommonItems = Math.max(1, plugin.getConfig().getInt("loot.uncommon-items", 5));
        this.rareItems = Math.max(1, plugin.getConfig().getInt("loot.rare-items", 6));
        this.chestsPerStructure = Math.max(1, plugin.getConfig().getInt("structures.chests-per-structure", 1));
        this.structureSeparation = Math.max(8, plugin.getConfig().getInt("structures.min-separation", 24));
        this.treeClusters = Math.max(0, plugin.getConfig().getInt("structures.resource-trees", 24));
        this.oreClusters = Math.max(0, plugin.getConfig().getInt("structures.resource-ores", 30));
        this.farmClusters = Math.max(0, plugin.getConfig().getInt("structures.resource-farms", 12));
        reloadStructures();
        loadLootPools();
    }

    private void loadStructureWeights() {
        structureWeights.clear();
        ConfigurationSection types = plugin.getConfig().getConfigurationSection("structures.types");
        if (types != null) {
            for (Map.Entry<String, Object> entry : types.getValues(false).entrySet()) {
                int weight = Math.max(0, asInt(entry.getValue(), 0));
                String name = entry.getKey().toLowerCase(Locale.ROOT);
                if (weight > 0 && (BUILT_IN_STRUCTURES.contains(name) || customStructures.containsKey(name))) {
                    structureWeights.put(name, weight);
                } else if (weight > 0) {
                    plugin.getLogger().warning("Ignoring structure weight for unknown structure '" + name + "'.");
                }
            }
        }
        if (structureWeights.isEmpty()) {
            structureWeights.put("ruin", 25);
            structureWeights.put("watchtower", 20);
            structureWeights.put("campsite", 20);
            structureWeights.put("supply_depot", 15);
            structureWeights.put("village", 10);
            structureWeights.put("hidden_cache", 10);
        }
    }

    public synchronized void reloadStructures() {
        loadCustomStructures();
        loadStructureWeights();
    }

    public synchronized List<String> customStructureNames() {
        return customStructures.keySet().stream().sorted().toList();
    }

    public synchronized int saveCustomStructure(String rawName, Location first, Location second) throws IOException {
        String name = rawName.toLowerCase(Locale.ROOT);
        if (!name.matches("[a-z0-9_-]{1,32}") || BUILT_IN_STRUCTURES.contains(name)) {
            throw new IllegalArgumentException("Use a unique name of 1-32 letters, numbers, underscores or hyphens.");
        }
        if (first == null || second == null || first.getWorld() == null
                || first.getWorld() != second.getWorld()) {
            throw new IllegalArgumentException("Both corners must be selected in the same world.");
        }

        int minX = Math.min(first.getBlockX(), second.getBlockX());
        int maxX = Math.max(first.getBlockX(), second.getBlockX());
        int minY = Math.min(first.getBlockY(), second.getBlockY());
        int maxY = Math.max(first.getBlockY(), second.getBlockY());
        int minZ = Math.min(first.getBlockZ(), second.getBlockZ());
        int maxZ = Math.max(first.getBlockZ(), second.getBlockZ());
        int width = maxX - minX + 1;
        int height = maxY - minY + 1;
        int depth = maxZ - minZ + 1;
        long volume = (long) width * height * depth;
        if (width > 64 || height > 64 || depth > 64) {
            throw new IllegalArgumentException("Each selection dimension must be 64 blocks or less.");
        }
        if (volume > TEMPLATE_MAX_VOLUME) {
            throw new IllegalArgumentException("Selection is too large; maximum volume is "
                    + TEMPLATE_MAX_VOLUME + " blocks.");
        }

        int originX = (minX + maxX) / 2;
        int originZ = (minZ + maxZ) / 2;
        List<Map<String, Object>> blocks = new ArrayList<>();
        World world = first.getWorld();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (block.getType().isAir()) {
                        continue;
                    }
                    Map<String, Object> saved = new LinkedHashMap<>();
                    saved.put("x", x - originX);
                    saved.put("y", y - minY);
                    saved.put("z", z - originZ);
                    saved.put("data", block.getBlockData().getAsString());
                    blocks.add(saved);
                }
            }
        }
        if (blocks.isEmpty()) {
            throw new IllegalArgumentException("The selected area contains no non-air blocks.");
        }

        Path directory = plugin.getDataFolder().toPath().resolve("custom-structures");
        Files.createDirectories(directory);
        YamlConfiguration template = new YamlConfiguration();
        template.set("version", 1);
        template.set("blocks", blocks);
        template.save(directory.resolve(name + ".yml").toFile());

        String weightPath = "structures.types." + name;
        if (!plugin.getConfig().contains(weightPath)) {
            plugin.getConfig().set(weightPath, 10);
            plugin.saveConfig();
        }
        reloadStructures();
        return blocks.size();
    }

    private void loadCustomStructures() {
        customStructures.clear();
        Path directory = plugin.getDataFolder().toPath().resolve("custom-structures");
        if (!Files.isDirectory(directory)) {
            return;
        }
        try (var files = Files.list(directory)) {
            files.filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".yml"))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .forEach(this::loadCustomStructure);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not list custom structures: " + e.getMessage());
        }
    }

    private void loadCustomStructure(Path path) {
        String fileName = path.getFileName().toString();
        String name = fileName.substring(0, fileName.length() - 4).toLowerCase(Locale.ROOT);
        if (!name.matches("[a-z0-9_-]{1,32}") || BUILT_IN_STRUCTURES.contains(name)) {
            plugin.getLogger().warning("Ignoring custom structure file with invalid or reserved name: " + fileName);
            return;
        }
        try {
            YamlConfiguration template = YamlConfiguration.loadConfiguration(path.toFile());
            List<TemplateBlock> blocks = new ArrayList<>();
            int radius = 0;
            int height = 0;
            for (Map<?, ?> raw : template.getMapList("blocks")) {
                Object rawData = raw.get("data");
                if (rawData == null) {
                    throw new IllegalArgumentException("Block entry is missing block data.");
                }
                int x = asInt(raw.get("x"), Integer.MIN_VALUE);
                int y = asInt(raw.get("y"), Integer.MIN_VALUE);
                int z = asInt(raw.get("z"), Integer.MIN_VALUE);
                if (x == Integer.MIN_VALUE || y < 0 || y >= 64 || z == Integer.MIN_VALUE
                        || Math.abs(x) > 32 || Math.abs(z) > 32 || blocks.size() >= TEMPLATE_MAX_VOLUME) {
                    throw new IllegalArgumentException("Block coordinates are outside template limits.");
                }
                BlockData data = Bukkit.createBlockData(String.valueOf(rawData));
                if (!data.getMaterial().isAir()) {
                    blocks.add(new TemplateBlock(x, y, z, data));
                    radius = Math.max(radius, Math.max(Math.abs(x), Math.abs(z)));
                    height = Math.max(height, y + 1);
                }
            }
            if (blocks.isEmpty()) {
                throw new IllegalArgumentException("Template has no non-air blocks.");
            }
            customStructures.put(name, new CustomStructure(List.copyOf(blocks), radius, height));
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("Could not load custom structure '" + name + "': " + e.getMessage());
        }
    }

    private void loadLootPools() {
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("loot.pools");
        if (section != null) {
            for (String tier : List.of("common", "uncommon", "rare")) {
                List<WeightedItem> items = new ArrayList<>();
                for (Map<?, ?> raw : section.getMapList(tier)) {
                    String materialName = String.valueOf(raw.get("material"));
                    Material material = Material.matchMaterial(materialName.replace("minecraft:", ""));
                    if (material == null) {
                        continue;
                    }
                    int weight = Math.max(0, asInt(raw.get("weight"), 1));
                    int min = Math.max(1, asInt(raw.get("min"), 1));
                    int max = Math.max(min, asInt(raw.get("max"), min));
                    if (weight > 0) {
                        items.add(new WeightedItem(material, weight, min, max));
                    }
                }
                if (!items.isEmpty()) {
                    pools.put(tier, items);
                }
            }
        }
        for (String tier : List.of("common", "uncommon", "rare")) {
            pools.putIfAbsent(tier, defaultPool(tier));
        }
    }

    private static List<WeightedItem> defaultPool(String tier) {
        List<WeightedItem> items = new ArrayList<>();
        if (tier.equals("rare")) {
            items.add(new WeightedItem(Material.ENCHANTED_GOLDEN_APPLE, 10, 1, 1));
            items.add(new WeightedItem(Material.DIAMOND_SWORD, 12, 1, 1));
            items.add(new WeightedItem(Material.DIAMOND_CHESTPLATE, 10, 1, 1));
            items.add(new WeightedItem(Material.DIAMOND_HELMET, 8, 1, 1));
            items.add(new WeightedItem(Material.DIAMOND_PICKAXE, 8, 1, 1));
            items.add(new WeightedItem(Material.DIAMOND_LEGGINGS, 8, 1, 1));
            items.add(new WeightedItem(Material.DIAMOND_BOOTS, 8, 1, 1));
            items.add(new WeightedItem(Material.GOLDEN_APPLE, 12, 2, 4));
            items.add(new WeightedItem(Material.IRON_INGOT, 14, 12, 24));
            items.add(new WeightedItem(Material.OBSIDIAN, 10, 4, 8));
        } else if (tier.equals("uncommon")) {
            items.add(new WeightedItem(Material.IRON_SWORD, 18, 1, 1));
            items.add(new WeightedItem(Material.IRON_CHESTPLATE, 10, 1, 1));
            items.add(new WeightedItem(Material.SHIELD, 12, 1, 1));
            items.add(new WeightedItem(Material.BOW, 10, 1, 1));
            items.add(new WeightedItem(Material.FISHING_ROD, 10, 1, 1));
            items.add(new WeightedItem(Material.GOLDEN_APPLE, 8, 1, 2));
            items.add(new WeightedItem(Material.TNT, 8, 2, 4));
            items.add(new WeightedItem(Material.IRON_INGOT, 20, 4, 10));
            items.add(new WeightedItem(Material.OAK_LOG, 12, 8, 16));
            items.add(new WeightedItem(Material.COAL, 12, 8, 16));
        } else {
            items.add(new WeightedItem(Material.STONE_SWORD, 18, 1, 1));
            items.add(new WeightedItem(Material.LEATHER_CHESTPLATE, 10, 1, 1));
            items.add(new WeightedItem(Material.LEATHER_HELMET, 8, 1, 1));
            items.add(new WeightedItem(Material.COOKED_BEEF, 20, 3, 6));
            items.add(new WeightedItem(Material.BREAD, 15, 4, 8));
            items.add(new WeightedItem(Material.ARROW, 20, 12, 24));
            items.add(new WeightedItem(Material.OAK_PLANKS, 18, 8, 16));
            items.add(new WeightedItem(Material.COBBLESTONE, 18, 12, 24));
            items.add(new WeightedItem(Material.COAL, 12, 3, 8));
            items.add(new WeightedItem(Material.RAW_IRON, 10, 2, 6));
            items.add(new WeightedItem(Material.STRING, 10, 3, 8));
        }
        return items;
    }

    public synchronized void clear() {
        for (ChestEntry entry : chests) {
            BlockState state = entry.location().getBlock().getState(false);
            if (state instanceof Chest chest) {
                chest.getInventory().clear();
            }
        }
        for (int i = changedBlocks.size() - 1; i >= 0; i--) {
            SavedBlock saved = changedBlocks.get(i);
            saved.location().getBlock().setBlockData(saved.original(), false);
        }
        changedBlocks.clear();
        managedKeys.clear();
        chests.clear();
    }

    public synchronized void placeStructures(World world, int count, int minDistance, int maxDistance) {
        clear();
        Random random = new Random();
        List<Location> used = new ArrayList<>();
        Map<String, Integer> typeCounts = new HashMap<>();
        int placed = 0;
        for (int attempt = 0; attempt < count * 16 && placed < count; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double distance = minDistance + random.nextDouble() * Math.max(1.0, maxDistance - minDistance);
            Location center = world.getWorldBorder().getCenter();
            int x = (int) Math.round(center.getX() + Math.cos(angle) * distance);
            int z = (int) Math.round(center.getZ() + Math.sin(angle) * distance);
            if (tooClose(x, z, used, structureSeparation)) {
                continue;
            }
            String type = pickStructureType(random);
            int radius = structureRadius(type);
            if (!insideWorldBorder(world, x, z, radius)) {
                continue;
            }
            int ground = findSuitableGround(world, x, z, radius);
            if (ground == Integer.MIN_VALUE || ground + structureHeight(type) >= world.getMaxHeight()) {
                continue;
            }
            if (!isPlacementAreaClear(world, x, ground + 1, z, type, radius, structureHeight(type))) {
                continue;
            }
            CustomStructure custom = customStructures.get(type);
            if (custom != null) {
                placeCustomStructure(world, x, ground + 1, z, custom);
            } else {
                switch (type) {
                    case "watchtower" -> buildWatchtower(world, x, ground, z);
                    case "campsite" -> buildCampsite(world, x, ground, z);
                    case "supply_depot" -> buildSupplyDepot(world, x, ground, z);
                    case "village" -> buildVillage(world, x, ground, z);
                    case "hidden_cache" -> buildHiddenCache(world, x, ground, z);
                    default -> buildRuin(world, x, ground, z);
                }
            }
            typeCounts.merge(type, 1, Integer::sum);
            used.add(new Location(world, x, ground, z));
            placed++;
        }
        placeResourceClusters(world, minDistance, maxDistance, used, random);
        plugin.getLogger().info("Placed " + placed + " randomized arena structures " + typeCounts);
        restockChests();
    }

    private int structureRadius(String type) {
        CustomStructure custom = customStructures.get(type);
        if (custom != null) {
            return custom.radius();
        }
        return switch (type) {
            case "village" -> 8;
            case "watchtower", "campsite", "supply_depot", "hidden_cache" -> 3;
            default -> 4;
        };
    }

    private int structureHeight(String type) {
        CustomStructure custom = customStructures.get(type);
        if (custom != null) {
            return custom.height();
        }
        return switch (type) {
            case "ruin" -> 4;
            case "watchtower" -> 6;
            case "campsite", "supply_depot" -> 2;
            case "village" -> 3;
            case "hidden_cache" -> 3;
            default -> 16;
        };
    }

    private boolean insideWorldBorder(World world, int x, int z, int radius) {
        WorldBorder border = world.getWorldBorder();
        Location center = border.getCenter();
        double halfSize = border.getSize() / 2.0 - BORDER_MARGIN;
        return halfSize >= radius
                && x - radius >= center.getX() - halfSize
                && x + radius <= center.getX() + halfSize
                && z - radius >= center.getZ() - halfSize
                && z + radius <= center.getZ() + halfSize;
    }

    private int findSuitableGround(World world, int x, int z, int radius) {
        int[][] samples = {
                {0, 0}, {-radius, -radius}, {-radius, radius},
                {radius, -radius}, {radius, radius},
                {-radius, 0}, {radius, 0}, {0, -radius}, {0, radius}
        };
        int ground = Integer.MIN_VALUE;
        int lowest = Integer.MAX_VALUE;
        for (int[] sample : samples) {
            int sampleX = x + sample[0];
            int sampleZ = z + sample[1];
            int chunkX = sampleX >> 4;
            int chunkZ = sampleZ >> 4;
            if (!world.isChunkLoaded(chunkX, chunkZ)) {
                world.loadChunk(chunkX, chunkZ);
            }
            Block surface = world.getHighestBlockAt(sampleX, sampleZ, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            Material material = surface.getType();
            if (!material.isSolid() || material == Material.BEDROCK
                    || material == Material.MAGMA_BLOCK || material == Material.CACTUS
                    || material == Material.FIRE || material == Material.LAVA) {
                return Integer.MIN_VALUE;
            }
            ground = Math.max(ground, surface.getY());
            lowest = Math.min(lowest, surface.getY());
        }
        return ground - lowest > 1 ? Integer.MIN_VALUE : ground;
    }

    private boolean isPlacementAreaClear(World world, int x, int minY, int z,
                                         String type, int radius, int height) {
        return isPlacementAreaClear(world, x, minY, z, radius, height, customStructures.get(type));
    }

    private boolean isPlacementAreaClear(World world, int x, int minY, int z,
                                         int radius, int height, CustomStructure custom) {
        int minX = x - radius;
        int maxX = x + radius;
        int minZ = z - radius;
        int maxZ = z + radius;
        for (int chunkX = minX >> 4; chunkX <= maxX >> 4; chunkX++) {
            for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; chunkZ++) {
                if (!world.isChunkLoaded(chunkX, chunkZ)) {
                    world.loadChunk(chunkX, chunkZ);
                }
            }
        }

        if (custom != null) {
            for (TemplateBlock block : custom.blocks()) {
                if (!world.getBlockAt(x + block.x(), minY + block.y(), z + block.z()).getType().isAir()) {
                    return false;
                }
            }
            return true;
        }
        for (int blockX = minX; blockX <= maxX; blockX++) {
            for (int blockZ = minZ; blockZ <= maxZ; blockZ++) {
                for (int y = minY; y < minY + height; y++) {
                    if (!world.getBlockAt(blockX, y, blockZ).getType().isAir()) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private void placeCustomStructure(World world, int x, int y, int z, CustomStructure structure) {
        for (TemplateBlock block : structure.blocks()) {
            int blockX = x + block.x();
            int blockY = y + block.y();
            int blockZ = z + block.z();
            set(world, blockX, blockY, blockZ, block.data());
            if (block.data().getMaterial() == Material.CHEST
                    || block.data().getMaterial() == Material.TRAPPED_CHEST) {
                chests.add(new ChestEntry(new Location(world, blockX, blockY, blockZ), null));
            }
        }
    }

    private void placeResourceClusters(World world, int minDistance, int maxDistance,
                                       List<Location> used, Random random) {
        int trees = placeClusters(world, minDistance, maxDistance, used, random, treeClusters, 10, "tree");
        int ores = placeClusters(world, minDistance, maxDistance, used, random, oreClusters, 10, "ore");
        int farms = placeClusters(world, minDistance, maxDistance, used, random, farmClusters, 10, "farm");
        plugin.getLogger().info("Resource clusters: trees=" + trees + " ores=" + ores + " farms=" + farms);
    }

    private int placeClusters(World world, int minDistance, int maxDistance, List<Location> used,
                              Random random, int count, int separation, String kind) {
        int placed = 0;
        for (int attempt = 0; attempt < count * 20 && placed < count; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0;
            double distance = minDistance + random.nextDouble() * Math.max(1.0, maxDistance - minDistance);
            Location center = world.getWorldBorder().getCenter();
            int x = (int) Math.round(center.getX() + Math.cos(angle) * distance);
            int z = (int) Math.round(center.getZ() + Math.sin(angle) * distance);
            if (tooClose(x, z, used, separation)) {
                continue;
            }
            int radius = kind.equals("tree") ? 6 : 3;
            if (!insideWorldBorder(world, x, z, radius)) {
                continue;
            }
            int ground = findSuitableGround(world, x, z, radius);
            int height = kind.equals("tree") ? 8 : 2;
            if (ground == Integer.MIN_VALUE || ground + height >= world.getMaxHeight()
                    || !isPlacementAreaClear(world, x, ground + 1, z, radius, height, null)) {
                continue;
            }
            switch (kind) {
                case "tree" -> buildTreeCluster(world, x, ground, z, random);
                case "ore" -> buildOreCluster(world, x, ground, z, random);
                default -> buildFarmCluster(world, x, ground, z);
            }
            used.add(new Location(world, x, ground, z));
            placed++;
        }
        return placed;
    }

    public synchronized void restockChests() {
        Random random = new Random();
        Map<String, Integer> tiers = new HashMap<>();
        for (ChestEntry entry : chests) {
            BlockState state = entry.location().getBlock().getState(false);
            if (!(state instanceof Chest chest)) {
                continue;
            }
            Inventory inventory = chest.getBlockInventory();
            inventory.clear();
            String tier = entry.forcedTier() == null ? pickTier(random) : entry.forcedTier();
            tiers.merge(tier, 1, Integer::sum);
            int items = switch (tier) {
                case "rare" -> rareItems;
                case "uncommon" -> uncommonItems;
                default -> commonItems;
            };
            for (int i = 0; i < items; i++) {
                inventory.setItem(i, lootItem(tier, random));
            }
            chest.update(true, false);
        }
        String first = chests.isEmpty() ? "none" : String.format("%d,%d,%d",
                chests.get(0).location().getBlockX(),
                chests.get(0).location().getBlockY(),
                chests.get(0).location().getBlockZ());
        plugin.getLogger().info("Loot chests ready: " + chests.size() + " " + tiers + " (first " + first + ")");
    }

    private String pickStructureType(Random random) {
        int total = structureWeights.values().stream().mapToInt(Integer::intValue).sum();
        int roll = random.nextInt(Math.max(1, total));
        int cursor = 0;
        for (Map.Entry<String, Integer> entry : structureWeights.entrySet()) {
            cursor += entry.getValue();
            if (roll < cursor) {
                return entry.getKey();
            }
        }
        return "ruin";
    }

    private boolean tooClose(int x, int z, List<Location> used, int minimum) {
        for (Location location : used) {
            if (Math.abs(location.getBlockX() - x) < minimum && Math.abs(location.getBlockZ() - z) < minimum) {
                return true;
            }
        }
        return false;
    }

    private void buildRuin(World world, int x, int ground, int z) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                Material material = (Math.abs(dx) == 3 || Math.abs(dz) == 3)
                        ? Material.MOSSY_COBBLESTONE : Material.COBBLESTONE;
                set(world, x + dx, ground + 1, z + dz, material);
            }
        }
        for (int y = ground + 2; y <= ground + 4; y++) {
            set(world, x - 3, y, z - 3, Material.OAK_LOG);
            set(world, x + 3, y, z - 3, Material.OAK_LOG);
            set(world, x - 3, y, z + 3, Material.OAK_LOG);
            set(world, x + 3, y, z + 3, Material.OAK_LOG);
        }
        for (int dx = -2; dx <= 2; dx++) {
            if (Math.abs(dx) > 1) {
                set(world, x + dx, ground + 2, z - 3, Material.MOSSY_COBBLESTONE);
                set(world, x + dx, ground + 2, z + 3, Material.MOSSY_COBBLESTONE);
            }
        }
        placeChests(world, x, ground + 2, z,
                new int[][]{{0, 0}, {-2, -2}, {2, 2}, {2, -2}, {-2, 2}}, null, chestsPerStructure);
    }

    private void buildWatchtower(World world, int x, int ground, int z) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                set(world, x + dx, ground + 1, z + dz, Material.STONE_BRICKS);
            }
        }
        for (int y = ground + 2; y <= ground + 5; y++) {
            set(world, x - 2, y, z - 2, Material.STONE_BRICKS);
            set(world, x + 2, y, z - 2, Material.STONE_BRICKS);
            set(world, x - 2, y, z + 2, Material.STONE_BRICKS);
            set(world, x + 2, y, z + 2, Material.STONE_BRICKS);
            set(world, x - 2, y, z, Material.STONE_BRICKS);
            set(world, x + 2, y, z, Material.STONE_BRICKS);
        }
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                set(world, x + dx, ground + 6, z + dz, Material.STONE_BRICKS);
            }
        }
        placeChests(world, x, ground + 2, z,
                new int[][]{{0, 0}, {-1, -1}, {1, 1}, {1, -1}, {-1, 1}}, null, chestsPerStructure);
    }

    private void buildCampsite(World world, int x, int ground, int z) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                set(world, x + dx, ground + 1, z + dz, Material.OAK_PLANKS);
            }
        }
        set(world, x, ground + 2, z, Material.CAMPFIRE);
        set(world, x - 2, ground + 2, z + 2, Material.OAK_LOG);
        set(world, x + 2, ground + 2, z - 2, Material.OAK_LOG);
        set(world, x + 2, ground + 2, z + 2, Material.HAY_BLOCK);
        set(world, x - 2, ground + 2, z - 2, Material.HAY_BLOCK);
        placeChests(world, x, ground + 2, z,
                new int[][]{{1, 0}, {-1, 0}}, "common", Math.min(2, chestsPerStructure + 1));
    }

    private void buildSupplyDepot(World world, int x, int ground, int z) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                set(world, x + dx, ground + 1, z + dz, Material.STONE_BRICKS);
            }
        }
        for (int dx = -3; dx <= 3; dx++) {
            set(world, x + dx, ground + 2, z - 2, Material.IRON_BLOCK);
            set(world, x + dx, ground + 2, z + 2, Material.IRON_BLOCK);
        }
        for (int dz = -1; dz <= 1; dz++) {
            set(world, x - 3, ground + 2, z + dz, Material.IRON_BLOCK);
            set(world, x + 3, ground + 2, z + dz, Material.IRON_BLOCK);
        }
        placeChests(world, x, ground + 2, z,
                new int[][]{{-1, 0}, {1, 0}, {0, 1}}, "uncommon", Math.min(3, chestsPerStructure + 2));
    }

    private void buildVillage(World world, int x, int ground, int z) {
        int[][] houses = {{-6, 0}, {6, 0}, {0, 6}};
        for (int[] house : houses) {
            int hx = x + house[0];
            int hz = z + house[1];
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    set(world, hx + dx, ground + 1, hz + dz, Material.COBBLESTONE);
                }
            }
            for (int dx = -2; dx <= 2; dx++) {
                set(world, hx + dx, ground + 2, hz - 2, Material.OAK_PLANKS);
                set(world, hx + dx, ground + 2, hz + 2, Material.OAK_PLANKS);
            }
            for (int dz = -1; dz <= 1; dz++) {
                set(world, hx - 2, ground + 2, hz + dz, Material.OAK_PLANKS);
                set(world, hx + 2, ground + 2, hz + dz, Material.OAK_PLANKS);
            }
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    set(world, hx + dx, ground + 3, hz + dz, Material.OAK_SLAB);
                }
            }
            placeChests(world, hx, ground + 2, hz,
                    new int[][]{{0, 0}}, "uncommon", 1);
        }
    }

    private void buildHiddenCache(World world, int x, int ground, int z) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                set(world, x + dx, ground + 1, z + dz, Material.MOSSY_COBBLESTONE);
            }
        }
        for (int y = ground + 2; y <= ground + 3; y++) {
            for (int dx = -2; dx <= 2; dx++) {
                set(world, x + dx, y, z - 2, Material.MOSSY_COBBLESTONE);
            }
            for (int dz = -2; dz <= 2; dz++) {
                set(world, x - 2, y, z + dz, Material.MOSSY_COBBLESTONE);
                set(world, x + 2, y, z + dz, Material.MOSSY_COBBLESTONE);
            }
        }
        placeChests(world, x, ground + 2, z, new int[][]{{0, 0}}, "rare", 1);
    }

    private void buildTreeCluster(World world, int x, int ground, int z, Random random) {
        int trees = 2 + random.nextInt(3);
        for (int i = 0; i < trees; i++) {
            int tx = x + random.nextInt(7) - 3;
            int tz = z + random.nextInt(7) - 3;
            int height = 4 + random.nextInt(3);
            for (int y = ground + 1; y <= ground + height; y++) {
                set(world, tx, y, tz, Material.OAK_LOG);
            }
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (Math.abs(dx) == 2 && Math.abs(dz) == 2) {
                        continue;
                    }
                    set(world, tx + dx, ground + height, z + dz, Material.OAK_LEAVES);
                }
            }
            set(world, tx, ground + height + 1, tz, Material.OAK_LEAVES);
        }
    }

    private void buildOreCluster(World world, int x, int ground, int z, Random random) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                set(world, x + dx, ground + 1, z + dz, Material.STONE);
            }
        }
        Material[] ores = {Material.COAL_ORE, Material.IRON_ORE, Material.COPPER_ORE};
        for (int i = 0; i < 10 + random.nextInt(6); i++) {
            int ox = x + random.nextInt(5) - 2;
            int oz = z + random.nextInt(5) - 2;
            int oy = ground + 1 + (random.nextBoolean() ? 0 : 1);
            set(world, ox, oy, oz, ores[random.nextInt(ores.length)]);
        }
    }

    private void buildFarmCluster(World world, int x, int ground, int z) {
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                set(world, x + dx, ground + 1, z + dz, Material.FARMLAND);
            }
        }
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx == 2 && dz == 2) {
                    set(world, x + dx, ground + 1, z + dz, Material.WATER);
                } else {
                    set(world, x + dx, ground + 2, z + dz, Material.WHEAT);
                }
            }
        }
        set(world, x - 3, ground + 1, z, Material.HAY_BLOCK);
        set(world, x - 3, ground + 2, z, Material.HAY_BLOCK);
    }

    private void placeChests(World world, int x, int y, int z, int[][] offsets,
                             String forcedTier, int count) {
        int limit = Math.min(count, offsets.length);
        for (int i = 0; i < limit; i++) {
            int cx = x + offsets[i][0];
            int cz = z + offsets[i][1];
            set(world, cx, y, cz, Material.CHEST);
            chests.add(new ChestEntry(new Location(world, cx, y, cz), forcedTier));
        }
    }

    /** Records a player block change so the next lobby reset can restore the original block. */
    public synchronized void recordEdit(Block block) {
        String key = key(block.getLocation());
        if (managedKeys.contains(key)) {
            return;
        }
        managedKeys.add(key);
        changedBlocks.add(new SavedBlock(block.getLocation().clone(), block.getBlockData()));
    }

    private void set(World world, int x, int y, int z, Material material) {
        Block block = world.getBlockAt(x, y, z);
        String key = key(block.getLocation());
        if (!managedKeys.contains(key)) {
            changedBlocks.add(new SavedBlock(block.getLocation().clone(), block.getBlockData()));
            managedKeys.add(key);
        }
        block.setType(material, false);
    }

    private void set(World world, int x, int y, int z, BlockData data) {
        Block block = world.getBlockAt(x, y, z);
        String key = key(block.getLocation());
        if (!managedKeys.contains(key)) {
            changedBlocks.add(new SavedBlock(block.getLocation().clone(), block.getBlockData()));
            managedKeys.add(key);
        }
        block.setBlockData(data.clone(), false);
    }

    private static String key(Location location) {
        return location.getWorld().getName() + ":" + location.getBlockX() + ","
                + location.getBlockY() + "," + location.getBlockZ();
    }

    private String pickTier(Random random) {
        int total = tierWeights.values().stream().mapToInt(Integer::intValue).sum();
        if (total <= 0) {
            return "common";
        }
        int roll = random.nextInt(total);
        int cursor = 0;
        for (Map.Entry<String, Integer> entry : tierWeights.entrySet()) {
            cursor += entry.getValue();
            if (roll < cursor) {
                return entry.getKey();
            }
        }
        return "common";
    }

    private ItemStack lootItem(String tier, Random random) {
        List<WeightedItem> items = pools.getOrDefault(tier, defaultPool(tier));
        int total = items.stream().mapToInt(WeightedItem::weight).sum();
        int roll = random.nextInt(Math.max(1, total));
        int cursor = 0;
        WeightedItem chosen = items.get(0);
        for (WeightedItem item : items) {
            cursor += item.weight();
            if (roll < cursor) {
                chosen = item;
                break;
            }
        }
        int amount = chosen.min() + random.nextInt(Math.max(1, chosen.max() - chosen.min() + 1));
        return new ItemStack(chosen.material(), amount);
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
}
