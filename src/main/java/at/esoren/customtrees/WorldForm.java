package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructureAccess;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.Material;

/**
 * The world form of 3x3 giants and 5x5 colossi: the species' world-tree shape grown at the size of the square
 * ({@link ScaledWorldTree}). Which squares get it depends only on the world seed and the square's position, so the
 * same square at the same place always grows the same tree (also its exact shape), and neighbours differ.
 * Planning is pure; {@link #place} writes through the caller's buffer.
 */
final class WorldForm {
    private WorldForm() {}

    /** Leaves decay at distance 7; the plan keeps only leaves within 6 blocks of wood. */
    static final int MAX_LEAF_DISTANCE = 6;

    /** Whether the square with this minimum corner grows the world form; {@code percent} 0 = never, 100 = always. */
    static boolean chosen(long worldSeed, int x, int y, int z, int percent) {
        if (percent <= 0) return false;
        if (percent >= 100) return true;
        return Long.remainderUnsigned(mix(worldSeed, x, y, z, 0x5CA1EDL), 100) < percent;
    }

    /** Shape seed of the world form at this place (independent of the game time). */
    static long seed(long worldSeed, int x, int y, int z) {
        return mix(worldSeed, x, y, z, 0xF0E5L);
    }

    /** Height and crown radius picked for one tree: inside the configured range plus the species' height bonus. */
    record Size(int height, int radius) {}

    /**
     * The world tree's crown radius is 44/160 of its height for every species; the world form keeps that proportion
     * starting from the configured canopy radius when that is larger. Wide-crowned species get a little more; birch and
     * spruce a little less (narrow stems, a narrow spire), as their existing giants and their world trees look.
     */
    static Size size(TreeSpecies species, long seed, int minHeight, int maxHeight, int canopyRadius, int heightBonus) {
        Random random = new Random(seed);
        int height = minHeight + random.nextInt(Math.max(1, maxHeight - minHeight + 1)) + heightBonus;
        height = Math.max(ScaledWorldTree.MIN_HEIGHT, Math.min(Math.min(ScaledWorldTree.MAX_HEIGHT, maxHeight + heightBonus), height));
        int adjust = switch (species) {
            case JUNGLE, ACACIA, CHERRY -> 3;
            case DARK_OAK, MANGROVE, PALE_OAK -> 1;
            case BIRCH -> -2;
            case SPRUCE -> -3; // keeps the narrow spire of its world tree
            default -> Poplar.is(species) ? -6 : 0; // poplar: a narrow column
        };
        int radius = Math.max(canopyRadius, (int) Math.round(height * 44 / 160.0)) + adjust + random.nextInt(3) - 1;
        radius = Math.max(ScaledWorldTree.MIN_RADIUS, Math.min(ScaledWorldTree.MAX_RADIUS, radius));
        return new Size(height, radius);
    }

    /**
     * Plan of one world-form tree relative to the minimum corner of the square (y 0 = sapling level), leaves farther
     * than {@link #MAX_LEAF_DISTANCE} from wood already removed. Every block stays below {@code maxHeight + heightBonus}.
     */
    static Map<StructurePos, Material> plan(TreeSpecies species, int width, long seed, int minHeight, int maxHeight,
            int canopyRadius, int heightBonus) {
        Size size = size(species, seed, minHeight, maxHeight, canopyRadius, heightBonus);
        Map<StructurePos, Material> raw = ScaledWorldTree.plan(species, width, seed * 0x9E3779B97F4A7C15L + 1,
                size.height(), size.radius());
        Map<StructurePos, Integer> distances = leafDistances(raw);
        Map<StructurePos, Material> result = new LinkedHashMap<>(raw.size() * 4 / 3 + 16);
        for (Map.Entry<StructurePos, Material> entry : raw.entrySet()) {
            if (leaves(entry.getValue()) && distances.getOrDefault(entry.getKey(), MAX_LEAF_DISTANCE + 1) > MAX_LEAF_DISTANCE) continue;
            result.put(entry.getKey(), entry.getValue());
        }
        // Curtains hanging from removed leaves would float.
        result.entrySet().removeIf(entry -> hanging(entry.getValue()) && !supported(result, entry.getKey()));
        return result;
    }

    /**
     * Writes a plan through a tree buffer at {@code origin} (the square's minimum corner): leaves as natural,
     * decaying leaves with their distance, vines on the faces that hold them, hanging moss with its tip; everything
     * else by type. The buffer keeps only free blocks, like for every other tree.
     */
    static void place(StructureAccess access, Map<StructurePos, Material> plan, StructurePos origin) {
        Map<StructurePos, Integer> distances = leafDistances(plan);
        Map<Material, BlockData> leafData = new java.util.EnumMap<>(Material.class);
        for (Map.Entry<StructurePos, Material> entry : plan.entrySet()) {
            StructurePos rel = entry.getKey(), at = origin.add(rel.x(), rel.y(), rel.z());
            Material material = entry.getValue();
            BlockData data = null;
            if (leaves(material)) {
                BlockData base = leafData.computeIfAbsent(material, Material::createBlockData);
                if (base instanceof Leaves) {
                    data = base.clone();
                    ((Leaves) data).setPersistent(false);
                    ((Leaves) data).setDistance(distances.getOrDefault(rel, MAX_LEAF_DISTANCE));
                }
            } else if (material == Material.VINE) {
                if (material.createBlockData() instanceof MultipleFacing vine) {
                    Set<BlockFace> faces = WorldTreeGrowth.vineFaces(plan, rel);
                    if (faces.isEmpty()) continue;
                    faces.forEach(face -> vine.setFace(face, true));
                    data = vine;
                }
            } else if (PaperCompat.PALE_HANGING_MOSS != null && material == PaperCompat.PALE_HANGING_MOSS) {
                data = PaperCompat.blocks().hangingMoss(material, plan.get(rel.add(0, -1, 0)) != material);
            }
            if (data != null) access.setBlockData(at.x(), at.y(), at.z(), data);
            else access.setType(at.x(), at.y(), at.z(), material);
        }
    }

    /** Vanilla leaf distance (1 = touches wood) for every leaf of the plan within reach; farther leaves are absent. */
    static Map<StructurePos, Integer> leafDistances(Map<StructurePos, Material> plan) {
        Map<StructurePos, Integer> distances = new HashMap<>();
        ArrayDeque<StructurePos> pending = new ArrayDeque<>();
        for (Map.Entry<StructurePos, Material> entry : plan.entrySet()) {
            if (!leaves(entry.getValue())) continue;
            StructurePos pos = entry.getKey();
            for (int[] d : FACES) {
                Material next = plan.get(pos.add(d[0], d[1], d[2]));
                if (next != null && wood(next)) { distances.put(pos, 1); pending.add(pos); break; }
            }
        }
        while (!pending.isEmpty()) {
            StructurePos pos = pending.removeFirst();
            int next = distances.get(pos) + 1;
            if (next > MAX_LEAF_DISTANCE) continue;
            for (int[] d : FACES) {
                StructurePos n = pos.add(d[0], d[1], d[2]);
                Material material = plan.get(n);
                if (material == null || !leaves(material)) continue;
                Integer old = distances.get(n);
                if (old == null || next < old) { distances.put(n, next); pending.addLast(n); }
            }
        }
        return distances;
    }

    static boolean wood(Material material) {
        String name = material.name();
        return name.endsWith("_LOG") || name.endsWith("_WOOD");
    }

    static boolean leaves(Material material) { return material.name().endsWith("_LEAVES"); }

    private static boolean hanging(Material material) {
        return material == Material.VINE || material.name().equals("PALE_HANGING_MOSS");
    }

    /** A vine or moss strand is held by a solid neighbour beside it or by a supported strand or block above. */
    private static boolean supported(Map<StructurePos, Material> plan, StructurePos pos) {
        for (StructurePos at = pos; ; at = at.add(0, 1, 0)) {
            Material here = plan.get(at);
            if (here == null) return false;
            if (!hanging(here)) return true;
            if (here == Material.VINE) for (int[] d : FACES) {
                if (d[1] != 0) continue;
                Material side = plan.get(at.add(d[0], 0, d[2]));
                if (side != null && !hanging(side)) return true;
            }
        }
    }

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    private static long mix(long worldSeed, int x, int y, int z, long salt) {
        long h = worldSeed ^ salt * 0x27D4EB2F165667C5L;
        h += x * 0x9E3779B97F4A7C15L;
        h = Long.rotateLeft(h, 23) ^ z * 0xC2B2AE3D27D4EB4FL;
        h = Long.rotateLeft(h, 17) + y * 0x165667B19E3779F9L;
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33;
        return h;
    }
}
