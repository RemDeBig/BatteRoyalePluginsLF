package com.xanderland.br.core;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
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

    private final JavaPlugin plugin;
    private final List<SavedBlock> changedBlocks = new ArrayList<>();
    private final List<ChestEntry> chests = new ArrayList<>();
    private final Set<String> managedKeys = new HashSet<>();
    private final Map<String, Integer> tierWeights = new LinkedHashMap<>();
    private final Map<String, List<WeightedItem>> pools = new LinkedHashMap<>();
    private final Map<String, Integer> structureWeights = new LinkedHashMap<>();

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
        loadStructureWeights();
        loadLootPools();
    }

    private void loadStructureWeights() {
        ConfigurationSection types = plugin.getConfig().getConfigurationSection("structures.types");
        if (types != null) {
            for (Map.Entry<String, Object> entry : types.getValues(false).entrySet()) {
                int weight = Math.max(0, asInt(entry.getValue(), 0));
                if (weight > 0) {
                    structureWeights.put(entry.getKey().toLowerCase(Locale.ROOT), weight);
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
            int x = (int) Math.round(Math.cos(angle) * distance);
            int z = (int) Math.round(Math.sin(angle) * distance);
            if (tooClose(x, z, used, structureSeparation)) {
                continue;
            }
            world.loadChunk(x >> 4, z >> 4);
            int ground = world.getHighestBlockAt(x, z).getY();
            String type = pickStructureType(random);
            switch (type) {
                case "watchtower" -> buildWatchtower(world, x, ground, z);
                case "campsite" -> buildCampsite(world, x, ground, z);
                case "supply_depot" -> buildSupplyDepot(world, x, ground, z);
                case "village" -> buildVillage(world, x, ground, z);
                case "hidden_cache" -> buildHiddenCache(world, x, ground, z);
                default -> buildRuin(world, x, ground, z);
            }
            typeCounts.merge(type, 1, Integer::sum);
            used.add(new Location(world, x, ground, z));
            placed++;
        }
        placeResourceClusters(world, minDistance, maxDistance, used, random);
        plugin.getLogger().info("Placed " + placed + " randomized arena structures " + typeCounts);
        restockChests();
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
            int x = (int) Math.round(Math.cos(angle) * distance);
            int z = (int) Math.round(Math.sin(angle) * distance);
            if (tooClose(x, z, used, separation)) {
                continue;
            }
            world.loadChunk(x >> 4, z >> 4);
            int ground = world.getHighestBlockAt(x, z).getY();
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
