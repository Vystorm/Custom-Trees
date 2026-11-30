package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;
import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Ground cover (1.51.0): a few bushes on the floor of new chunks, per biome group, from vanilla blocks only. A bush is
 * one log with a leaf blob (as the vanilla jungle bush), a clump is a low leaf heap over one log set into the ground,
 * plus sweet berry bushes and dead bushes. Jungles get nothing: vanilla already fills them with bushes.
 *
 * <p>The choice runs on the chunk snapshot off the main thread and only reads the chunk itself; every bush stays at
 * least {@link #EDGE} blocks inside the chunk, so it never touches a neighbour chunk. Work per chunk is bounded by
 * {@link #ATTEMPTS} columns of at most {@link #FLOOR_SEARCH} blocks each.
 */
record GroundCover(boolean enabled, double densityPercent, Map<String, List<Share>> byBiome, List<String> problems) {
    static final int ATTEMPTS = 12;
    static final int EDGE = 2;
    static final int FLOOR_SEARCH = 40;
    static final int MIN_DISTANCE = 4;
    static final double MAX_PER_CHUNK = 8;
    static final GroundCover OFF = new GroundCover(false, 0, Map.of(), List.of());

    GroundCover {
        byBiome = Collections.unmodifiableMap(new LinkedHashMap<>(byBiome));
        problems = List.copyOf(problems);
    }

    enum Shape { BUSH, CLUMP, HEDGE, BERRIES, DEAD_BUSH }

    /** One kind of cover: shape plus wood (log and leaves); {@code flowering} mixes flowering azalea leaves in. */
    record Kind(String id, Shape shape, Material log, Material leaves, boolean flowering) {
        static Kind parse(String id) {
            String name = id.toLowerCase(Locale.ROOT);
            if (name.equals("sweet-berries")) return new Kind(name, Shape.BERRIES, null, null, false);
            if (name.equals("dead-bush")) return new Kind(name, Shape.DEAD_BUSH, null, null, false);
            Shape shape = name.endsWith("-bush") ? Shape.BUSH : name.endsWith("-clump") ? Shape.CLUMP
                    : name.endsWith("-hedge") ? Shape.HEDGE : null;
            if (shape == null) return null;
            String wood = name.substring(0, name.lastIndexOf('-'));
            return switch (wood) {
                case "oak" -> new Kind(name, shape, Material.OAK_LOG, Material.OAK_LEAVES, false);
                case "birch" -> new Kind(name, shape, Material.BIRCH_LOG, Material.BIRCH_LEAVES, false);
                case "spruce" -> new Kind(name, shape, Material.SPRUCE_LOG, Material.SPRUCE_LEAVES, false);
                case "dark-oak" -> new Kind(name, shape, Material.DARK_OAK_LOG, Material.DARK_OAK_LEAVES, false);
                case "acacia" -> new Kind(name, shape, Material.ACACIA_LOG, Material.ACACIA_LEAVES, false);
                case "jungle" -> new Kind(name, shape, Material.JUNGLE_LOG, Material.JUNGLE_LEAVES, false);
                case "azalea" -> new Kind(name, shape, Material.OAK_LOG, Material.AZALEA_LEAVES, true);
                default -> null;
            };
        }
    }

    record Share(Kind kind, double perChunk) {
    }

    /** A chosen spot: the ground block is at {@code groundY}; {@code snowy} = the generator had laid snow there. */
    record Placement(Kind kind, int x, int groundY, int z, boolean snowy, long seed, List<int[]> run) {
        Placement(Kind kind, int x, int groundY, int z, boolean snowy, long seed) {
            this(kind, x, groundY, z, snowy, seed, List.<int[]>of(new int[] {x, groundY, z}));
        }
    }

    /** Read-only view of one chunk (world coordinates). */
    interface Reader {
        Material type(int x, int y, int z);

        int highestY(int x, int z);

        String biome(int x, int y, int z);
    }

    static GroundCover load(ConfigurationSection config, Predicate<String> knownBiome, boolean switchOn) {
        return load(config, knownBiome, switchOn, true);
    }

    /** {@code hedgesOn} false drops every hedge kind (switch ground-cover.hedges). */
    static GroundCover load(ConfigurationSection config, Predicate<String> knownBiome, boolean switchOn, boolean hedgesOn) {
        ConfigurationSection root = config == null ? null : config.getConfigurationSection("ground-cover");
        if (root == null) return OFF;
        List<String> problems = new ArrayList<>();
        double density = root.getDouble("density-percent", 100);
        if (density < 0 || density > 400) problems.add("ground-cover.density-percent must be from 0 to 400");
        density = Math.max(0, Math.min(400, density));
        Map<String, List<Share>> byBiome = new LinkedHashMap<>();
        ConfigurationSection groups = root.getConfigurationSection("groups");
        if (groups != null) for (String id : groups.getKeys(false)) {
            ConfigurationSection g = groups.getConfigurationSection(id);
            if (g == null) continue;
            List<Share> shares = new ArrayList<>();
            ConfigurationSection perChunk = g.getConfigurationSection("per-chunk");
            if (perChunk != null) for (String kindId : perChunk.getKeys(false)) {
                Kind kind = Kind.parse(kindId);
                double value = perChunk.getDouble(kindId, 0);
                if (kind == null) { problems.add("ground-cover.groups." + id + ": unknown kind " + kindId); continue; }
                if (value < 0 || value > MAX_PER_CHUNK) problems.add("ground-cover.groups." + id + ".per-chunk." + kindId + " must be from 0 to " + (int) MAX_PER_CHUNK);
                value = Math.max(0, Math.min(MAX_PER_CHUNK, value));
                if (value > 0 && (hedgesOn || kind.shape() != Shape.HEDGE)) shares.add(new Share(kind, value));
            }
            for (String biome : g.getStringList("biomes")) {
                if (!knownBiome.test(biome)) { problems.add("ground-cover.groups." + id + ": unknown biome " + biome); continue; }
                if (byBiome.putIfAbsent(biome, List.copyOf(shares)) != null) problems.add("ground-cover.groups." + id + ": " + biome + " is already in another group");
            }
        }
        return new GroundCover(switchOn && root.getBoolean("enabled", true), density, byBiome, problems);
    }

    static final Set<Material> SOIL = EnumSet.of(Material.GRASS_BLOCK, Material.PODZOL, Material.DIRT, Material.COARSE_DIRT,
            Material.ROOTED_DIRT, Material.MOSS_BLOCK);
    static final Set<Material> DRY_SOIL = EnumSet.of(Material.GRASS_BLOCK, Material.DIRT, Material.COARSE_DIRT,
            Material.SAND, Material.RED_SAND, Material.TERRACOTTA);

    /** Blocks a bush may take the place of: air, short grass and ferns, one snow layer, leaf litter. Never tall plants. */
    static boolean replaceable(Material type) {
        if (type == null) return false;
        if (type == Material.AIR || type == Material.CAVE_AIR || type == Material.FERN || type == Material.SNOW) return true;
        String name = type.name();
        return name.equals("SHORT_GRASS") || name.equals("GRASS") || name.equals("LEAF_LITTER");
    }

    /** What lies between the top of a column and its floor (crown, plants, snow). */
    private static boolean overFloor(Material type) {
        if (replaceable(type) || type == Material.VINE) return true;
        String name = type.name();
        return name.endsWith("_LEAVES") || name.endsWith("_FLOWER") || name.endsWith("_TULIP") || name.equals("TALL_GRASS")
                || name.equals("LARGE_FERN") || name.equals("DEAD_BUSH") || name.equals("SWEET_BERRY_BUSH")
                || name.equals("BUSH") || name.equals("FIREFLY_BUSH") || name.equals("COCOA");
    }

    /** Chooses the spots of one chunk; deterministic for the seed. */
    List<Placement> choose(Reader reader, long seed, int startX, int startZ, int minHeight) {
        List<Placement> out = new ArrayList<>();
        if (!enabled || densityPercent <= 0 || byBiome.isEmpty()) return out;
        Random random = new Random(seed);
        int span = 16 - 2 * EDGE;
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            int x = startX + EDGE + random.nextInt(span), z = startZ + EDGE + random.nextInt(span);
            double roll = random.nextDouble();
            long bushSeed = random.nextLong();
            int top = reader.highestY(x, z);
            int ground = Integer.MIN_VALUE;
            for (int y = top; y > Math.max(minHeight, top - FLOOR_SEARCH); y--) {
                Material type = reader.type(x, y, z);
                if (overFloor(type)) continue;
                ground = y;
                break;
            }
            if (ground == Integer.MIN_VALUE) continue;
            Material floor = reader.type(x, ground, z);
            Material above = reader.type(x, ground + 1, z);
            if (!replaceable(above)) continue;
            List<Share> shares = byBiome.get(reader.biome(x, ground + 1, z));
            if (shares == null || shares.isEmpty()) continue;
            double total = 0;
            for (Share share : shares) total += share.perChunk();
            double scale = densityPercent / 100.0 / ATTEMPTS;
            if (roll >= total * scale) continue;
            Kind kind = shares.get(shares.size() - 1).kind();
            double pick = roll / scale;
            for (Share share : shares) { if (pick < share.perChunk()) { kind = share.kind(); break; } pick -= share.perChunk(); }
            if (!(kind.shape() == Shape.DEAD_BUSH ? DRY_SOIL : SOIL).contains(floor)) continue;
            if (tooClose(out, x, z) || nearBuild(reader, x, ground, z, startX, startZ)) continue;
            if (kind.shape() == Shape.HEDGE) {
                // hedges grow where light reaches the floor: forest edges and clearings, rarely under a closed crown
                if (canopyAbove(reader, x, ground, top, z) && random.nextDouble() >= 0.3) continue;
                List<int[]> run = run(reader, new Random(bushSeed), x, ground, z, startX, startZ, minHeight);
                if (run.size() < 2) continue;
                out.add(new Placement(kind, x, ground, z, above == Material.SNOW, bushSeed, run));
                continue;
            }
            out.add(new Placement(kind, x, ground, z, above == Material.SNOW, bushSeed));
        }
        return out;
    }

    private static boolean tooClose(List<Placement> placed, int x, int z) {
        for (Placement p : placed) for (int[] c : p.run())
            if (Math.abs(c[0] - x) < MIN_DISTANCE && Math.abs(c[2] - z) < MIN_DISTANCE) return true;
        return false;
    }

    private static boolean canopyAbove(Reader reader, int x, int ground, int top, int z) {
        for (int y = ground + 2; y <= top; y++) if (reader.type(x, y, z).name().endsWith("_LEAVES")) return true;
        return false;
    }

    /** Built or structure blocks (paths, planks, cobblestone, farmland, glass, beds, rails ...): none may stand near cover. */
    static boolean built(Material type) {
        String n = type.name();
        return n.equals("DIRT_PATH") || n.equals("FARMLAND") || n.endsWith("_PLANKS") || n.startsWith("COBBLESTONE")
                || n.startsWith("MOSSY_COBBLESTONE") || n.endsWith("_STAIRS") || n.endsWith("_SLAB") || n.contains("FENCE")
                || n.contains("GLASS") || n.endsWith("_DOOR") || n.endsWith("TORCH") || n.endsWith("_BED") || n.equals("BELL")
                || n.equals("CHEST") || n.equals("BARREL") || n.equals("HAY_BLOCK") || n.endsWith("_WOOL") || n.endsWith("_CARPET")
                || n.equals("CRAFTING_TABLE") || n.endsWith("RAIL") || n.equals("BOOKSHELF") || n.equals("LANTERN")
                || n.endsWith("_BRICKS") || n.equals("BRICKS") || n.startsWith("STRIPPED_") || n.endsWith("_WALL")
                || n.equals("COMPOSTER") || n.equals("SMOOTH_STONE") || (n.endsWith("_TERRACOTTA") && n.contains("GLAZED"));
    }

    static final int BUILD_DISTANCE = 3;
    static final int MAX_HEDGE = 6;

    /** True when a built block lies within {@link #BUILD_DISTANCE} of the spot (only inside the chunk; bounded). */
    static boolean nearBuild(Reader reader, int x, int ground, int z, int startX, int startZ) {
        for (int dx = -BUILD_DISTANCE; dx <= BUILD_DISTANCE; dx++) for (int dz = -BUILD_DISTANCE; dz <= BUILD_DISTANCE; dz++) {
            int px = x + dx, pz = z + dz;
            if (px < startX || px >= startX + 16 || pz < startZ || pz >= startZ + 16) continue;
            for (int y = ground - 1; y <= ground + 3; y++) if (built(reader.type(px, y, pz))) return true;
        }
        return false;
    }

    /**
     * The cells of a hedge: 2 to 6 columns that wander from the start (mostly one direction, a side step now and then,
     * never a straight wall), following the terrain up or down one block, inside the chunk margin and away from builds.
     */
    static List<int[]> run(Reader reader, Random random, int x, int ground, int z, int startX, int startZ, int minHeight) {
        List<int[]> cells = new ArrayList<>();
        cells.add(new int[] {x, ground, z});
        int length = 2 + random.nextInt(MAX_HEDGE - 1);
        int[][] dirs = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
        int[] dir = dirs[random.nextInt(4)];
        int cx = x, cz = z, g = ground;
        for (int i = 1; i < length; i++) {
            int nx = cx + dir[0], nz = cz + dir[1];
            if (random.nextInt(3) == 0) { // side step: the run bends
                int side = random.nextBoolean() ? 1 : -1;
                nx += dir[1] * side;
                nz += dir[0] * side;
            }
            if (nx < startX + EDGE || nx >= startX + 16 - EDGE || nz < startZ + EDGE || nz >= startZ + 16 - EDGE) break;
            int ng = Integer.MIN_VALUE;
            for (int y = g + 2; y >= g - 2 && y > minHeight; y--) {
                if (overFloor(reader.type(nx, y, nz))) continue;
                ng = y;
                break;
            }
            if (ng == Integer.MIN_VALUE || Math.abs(ng - g) > 1 || !SOIL.contains(reader.type(nx, ng, nz))
                    || !replaceable(reader.type(nx, ng + 1, nz)) || nearBuild(reader, nx, ng, nz, startX, startZ)) break;
            cells.add(new int[] {nx, ng, nz});
            cx = nx;
            cz = nz;
            g = ng;
        }
        return cells;
    }

    /**
     * A hedge: leaves one block high over every cell of the run, two high on some, a side leaf here and there; the first
     * cell and every third one hide a log in the ground under their leaves, so no leaf is far from wood and the leaves
     * keep or decay like a vanilla bush.
     */
    static BlockPlan hedge(Placement placement) {
        Random random = new Random(placement.seed());
        BlockPlan plan = new BlockPlan();
        List<int[]> run = placement.run();
        boolean flowering = placement.kind().flowering();
        for (int i = 0; i < run.size(); i++) {
            int[] c = run.get(i);
            if (i % 3 == 0 || (i == run.size() - 1 && i % 3 == 2)) plan.log(c[0], c[1], c[2], Axis.Y);
            leaf(plan, random, c[0], c[1] + 1, c[2], flowering);
            if (random.nextInt(5) < 2) leaf(plan, random, c[0], c[1] + 2, c[2], flowering);
            if (random.nextInt(10) < 3) {
                int[] next = i + 1 < run.size() ? run.get(i + 1) : i > 0 ? run.get(i - 1) : new int[] {c[0] + 1, c[1], c[2]};
                int px = next[2] - c[2], pz = next[0] - c[0]; // perpendicular to the run
                int s = random.nextBoolean() ? 1 : -1;
                leaf(plan, random, c[0] + px * s, c[1] + 1, c[2] + pz * s, flowering);
            }
        }
        return plan;
    }

    /** The blocks of a bush or clump (null for berries and dead bushes, which are single plants). */
    static BlockPlan shape(Placement placement) {
        Kind kind = placement.kind();
        if (kind.shape() == Shape.HEDGE) return hedge(placement);
        if (kind.shape() != Shape.BUSH && kind.shape() != Shape.CLUMP) return null;
        Random random = new Random(placement.seed());
        int x = placement.x(), z = placement.z(), g = placement.groundY();
        BlockPlan plan = new BlockPlan();
        boolean flowering = kind.flowering();
        if (kind.shape() == Shape.BUSH) {
            plan.log(x, g + 1, z, Axis.Y);
            if (random.nextInt(5) < 3) {
                // small: a ring around the log and a cap
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    boolean corner = dx != 0 && dz != 0;
                    if ((dx != 0 || dz != 0) && (!corner || random.nextBoolean())) leaf(plan, random, x + dx, g + 1, z + dz, flowering);
                    if ((dx == 0 && dz == 0) || (!corner && random.nextInt(3) > 0)) leaf(plan, random, x + dx, g + 2, z + dz, flowering);
                }
            } else {
                blob(plan, random, x, g + 1, z, 1.9, 0.3, flowering);
                blob(plan, random, x, g + 2, z, 1.3, 0.2, flowering);
                if (random.nextBoolean()) leaf(plan, random, x, g + 3, z, flowering);
            }
        } else {
            plan.log(x, g, z, Axis.Y);
            blob(plan, random, x, g + 1, z, 1.6, 0.35, flowering);
            leaf(plan, random, x, g + 1, z, flowering);
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
                if ((dx == 0 && dz == 0) || (Math.abs(dx) + Math.abs(dz) == 1 && random.nextInt(3) == 0))
                    leaf(plan, random, x + dx, g + 2, z + dz, flowering);
        }
        return plan;
    }

    private static void blob(BlockPlan plan, Random random, int cx, int y, int cz, double radius, double ragged, boolean flowering) {
        int reach = (int) Math.ceil(radius);
        for (int dx = -reach; dx <= reach; dx++) for (int dz = -reach; dz <= reach; dz++) {
            double d = Math.sqrt(dx * dx + dz * dz);
            if (d > radius || (d > radius - 0.9 && random.nextDouble() < ragged)) continue;
            leaf(plan, random, cx + dx, y, cz + dz, flowering);
        }
    }

    private static void leaf(BlockPlan plan, Random random, int x, int y, int z, boolean flowering) {
        plan.leaf(x, y, z, flowering && random.nextInt(3) == 0);
    }

    /** Whether the cell may take a block of the plan: the buried log of a clump replaces the ground block itself. */
    static boolean placeable(Placement placement, StructurePos pos, Material current) {
        Shape shape = placement.kind().shape();
        if (shape == Shape.CLUMP || shape == Shape.HEDGE)
            for (int[] c : placement.run()) if (c[0] == pos.x() && c[1] == pos.y() && c[2] == pos.z()) return SOIL.contains(current);
        return replaceable(current);
    }
}
