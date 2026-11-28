package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.FileConfiguration;

/**
 * Trunk decorations planned into a tree before it is placed: creaking hearts in pale oak trunks
 * ({@code settings.pale-oak-hearts}) and cocoa pods on jungle trunks ({@code settings.jungle-cocoa}).
 * <p>
 * Planning is pure and reads the planned tree through a {@link View}, so every growth path (custom shapes, 2x2, giants,
 * colossi, world forms, 10x10 world trees, trees in new chunks, vanilla-grown trees) uses the same rules and the
 * result is written through that path's own buffer and grow event.
 * <ul>
 *   <li>Hearts: at most one per block of trunk width (1x1 one, 2x2 two, 3x3 three, 5x5 five, 10x10 ten); every possible
 *   heart is rolled on its own. A heart replaces an upright pale oak log of this tree that has an upright pale oak log of
 *   this tree directly above and below (vanilla's rule for an active heart), inside the sapling square, at least two
 *   rows above the foot row, with at least one side open (so it can be seen), each at its own height.</li>
 *   <li>Cocoa: one roll per tree (vanilla jungle trees: 20 %); then every open side of a jungle log of this tree in the
 *   lowest rows gets a pod with 25 % (as vanilla), facing the log, age 0 to 2, at most {@code max-per-width} pods per
 *   block of trunk width.</li>
 * </ul>
 */
final class TreeExtras {
    private TreeExtras() {}

    /** Lowest row above the foot row a heart may use (the foot row is the sapling square regrowth looks for). */
    static final int HEART_MIN_RISE = 2;
    /** Vanilla's chance per open log side once a tree carries cocoa. */
    static final double COCOA_SIDE_CHANCE = 0.25;
    static final double DEFAULT_HEART_PERCENT = 1.0;
    static final double DEFAULT_COCOA_PERCENT = 20.0;
    static final int DEFAULT_COCOA_PER_WIDTH = 4;
    static final int MAX_COCOA_PER_WIDTH = 16;

    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};
    private static final Comparator<StructurePos> ORDER = Comparator.comparingInt(StructurePos::y)
            .thenComparingInt(StructurePos::x).thenComparingInt(StructurePos::z);

    /** The settings of both decorations (keys under {@code settings.}). */
    record Options(boolean hearts, boolean heartsInPlantedTrees, double heartPlantedPercent,
            double heartGeneratedPercent, boolean cocoa, double cocoaPercent, int cocoaPerWidth) {
        static final Options DEFAULTS = new Options(true, true, DEFAULT_HEART_PERCENT, DEFAULT_HEART_PERCENT,
                true, DEFAULT_COCOA_PERCENT, DEFAULT_COCOA_PER_WIDTH);

        /** Chance per possible heart for a planted (grown from saplings) or a generated tree; 0 = none. */
        double heartPercent(boolean planted) {
            if (!hearts) return 0;
            if (planted) return heartsInPlantedTrees ? heartPlantedPercent : 0;
            return heartGeneratedPercent;
        }

        static Options read(FileConfiguration config) {
            return new Options(
                    config.getBoolean("settings.pale-oak-hearts", true),
                    config.getBoolean("settings.pale-oak-hearts-in-planted-trees", true),
                    percent(config, "pale-oak-heart-planted-percent", DEFAULT_HEART_PERCENT),
                    percent(config, "pale-oak-heart-generated-percent", DEFAULT_HEART_PERCENT),
                    config.getBoolean("settings.jungle-cocoa", true),
                    percent(config, "jungle-cocoa-percent", DEFAULT_COCOA_PERCENT),
                    perWidth(config));
        }

        private static double percent(FileConfiguration config, String key, double fallback) {
            double value = config.getDouble("settings." + key, fallback);
            if (!(value >= 0 && value <= 100)) {
                throw new TreeSettingsException("validation.world-form-percent", "setting", key, "min", 0, "max", 100);
            }
            return value;
        }

        private static int perWidth(FileConfiguration config) {
            int value = config.getInt("settings.jungle-cocoa-max-per-width", DEFAULT_COCOA_PER_WIDTH);
            if (value < 1 || value > MAX_COCOA_PER_WIDTH) {
                throw new TreeSettingsException("validation.world-form-percent", "setting", "jungle-cocoa-max-per-width",
                        "min", 1, "max", MAX_COCOA_PER_WIDTH);
            }
            return value;
        }
    }

    /** The planned tree as it will stand once placed. */
    interface View {
        /** The block at this position after the tree is placed (planned block, otherwise the world's). */
        Material type(int x, int y, int z);

        /** This tree places the block at this position. */
        boolean own(int x, int y, int z);

        /** The planned log here stands upright (axis y); true when the plan carries no axis. */
        boolean upright(int x, int y, int z);
    }

    /** The sapling square ({@code minX}, {@code minZ}, side {@code width}) and its row {@code footY}. */
    record Trunk(int minX, int minZ, int width, int footY) {
        Trunk {
            width = Math.max(1, width);
        }

        boolean contains(int x, int z) {
            return x >= minX && x < minX + width && z >= minZ && z < minZ + width;
        }
    }

    /** One cocoa pod: its position, the side of the log it hangs on (seen from the pod) and its age 0..2. */
    record Pod(StructurePos pos, BlockFace towardLog, int age) {}

    static int heartCap(int width) { return Math.max(1, width); }

    static int cocoaCap(int width, int perWidth) { return Math.max(0, perWidth) * Math.max(1, width); }

    /**
     * Where hearts go: {@link #heartCap} rolls of {@code percent} each (the first {@code guaranteed} always hit), each
     * hit takes a random free spot. Empty when the server has no creaking heart ({@code heart == null}, before 1.21.4).
     */
    static List<StructurePos> hearts(View view, Collection<StructurePos> blocks, Trunk trunk, double percent,
            int guaranteed, Random random, Material heart) {
        if (heart == null || (percent <= 0 && guaranteed <= 0)) return List.of();
        List<StructurePos> candidates = new ArrayList<>();
        for (StructurePos pos : blocks) if (heartSpot(view, trunk, pos)) candidates.add(pos);
        if (candidates.isEmpty()) return List.of();
        candidates.sort(ORDER);
        List<StructurePos> chosen = new ArrayList<>();
        Set<Integer> heights = new HashSet<>();
        for (int slot = 0; slot < heartCap(trunk.width()); slot++) {
            boolean hit = slot < guaranteed || random.nextDouble() * 100.0 < percent;
            if (!hit) continue;
            List<StructurePos> free = new ArrayList<>();
            for (StructurePos candidate : candidates) {
                if (heights.contains(candidate.y())) continue;
                // A heart needs the logs right above and below it: never stack two in one column.
                if (heights.contains(candidate.y() - 1) && chosen.contains(candidate.add(0, -1, 0))) continue;
                if (heights.contains(candidate.y() + 1) && chosen.contains(candidate.add(0, 1, 0))) continue;
                free.add(candidate);
            }
            if (free.isEmpty()) break;
            StructurePos pick = free.get(random.nextInt(free.size()));
            chosen.add(pick);
            heights.add(pick.y());
        }
        return List.copyOf(chosen);
    }

    /**
     * A spot for a heart: an upright pale oak log of this tree in the sapling square, two or more rows above the foot,
     * with upright pale oak logs of this tree above and below, and one side that is not trunk.
     */
    static boolean heartSpot(View view, Trunk trunk, StructurePos pos) {
        int x = pos.x(), y = pos.y(), z = pos.z();
        if (!trunk.contains(x, z) || y < trunk.footY() + HEART_MIN_RISE) return false;
        if (!uprightPaleLog(view, x, y, z) || !uprightPaleLog(view, x, y + 1, z) || !uprightPaleLog(view, x, y - 1, z)) {
            return false;
        }
        for (BlockFace side : SIDES) {
            if (!trunkBlock(view.type(x + side.getModX(), y, z + side.getModZ()))) return true;
        }
        return false;
    }

    private static boolean uprightPaleLog(View view, int x, int y, int z) {
        return paleWood(view.type(x, y, z)) && view.own(x, y, z) && view.upright(x, y, z);
    }

    /** Pale oak log or wood with bark (the block tag vanilla checks around a heart, without the stripped kinds). */
    static boolean paleWood(Material material) {
        return material != null && (material.name().equals("PALE_OAK_LOG") || material.name().equals("PALE_OAK_WOOD"));
    }

    static boolean jungleWood(Material material) {
        return material == Material.JUNGLE_LOG || material == Material.JUNGLE_WOOD;
    }

    static boolean heart(Material material) {
        return material != null && material.name().equals("CREAKING_HEART");
    }

    /** Wood or a heart: a side facing it is hidden inside the trunk. */
    private static boolean trunkBlock(Material material) {
        return heart(material) || TimberBlocks.family(material) != null;
    }

    private static boolean air(Material material) {
        return material == Material.AIR || material == Material.CAVE_AIR;
    }

    /**
     * Cocoa pods: one roll of {@code percent} for the tree, then each open side of the tree's jungle logs in the lowest
     * {@code 2 + width} rows (three rows for a single trunk, as vanilla) gets a pod with 25 % until the cap.
     * Empty when the server has no cocoa block.
     */
    static List<Pod> cocoa(View view, Collection<StructurePos> blocks, Trunk trunk, double percent, int perWidth,
            Random random, Material cocoa) {
        int cap = cocoaCap(trunk.width(), perWidth);
        if (cocoa == null || percent <= 0 || cap <= 0) return List.of();
        if (!(random.nextDouble() * 100.0 < percent)) return List.of();
        int top = trunk.footY() + 1 + trunk.width();
        List<StructurePos> logs = new ArrayList<>();
        for (StructurePos pos : blocks) {
            if (pos.y() >= trunk.footY() && pos.y() <= top && jungleWood(view.type(pos.x(), pos.y(), pos.z()))
                    && view.own(pos.x(), pos.y(), pos.z())) {
                logs.add(pos);
            }
        }
        logs.sort(ORDER);
        // Every open side of those logs, visited in a random order: a wide trunk with a root flare would otherwise fill
        // its cap on the lowest row alone.
        List<Pod> sides = new ArrayList<>();
        for (StructurePos log : logs) {
            for (BlockFace side : SIDES) {
                StructurePos front = log.add(side.getModX(), 0, side.getModZ());
                if (podSpace(view, front)) sides.add(new Pod(front, side.getOppositeFace(), 0));
            }
        }
        java.util.Collections.shuffle(sides, random);
        List<Pod> pods = new ArrayList<>();
        Set<StructurePos> taken = new HashSet<>();
        for (Pod side : sides) {
            if (taken.contains(side.pos()) || random.nextDouble() >= COCOA_SIDE_CHANCE) continue;
            pods.add(new Pod(side.pos(), side.towardLog(), random.nextInt(3)));
            taken.add(side.pos());
            if (pods.size() >= cap) break;
        }
        pods.sort(Comparator.comparing(Pod::pos, ORDER));
        return List.copyOf(pods);
    }

    /** Air, or a vine of this tree on the trunk (the shape hangs vines first; vanilla puts the pods first). */
    private static boolean podSpace(View view, StructurePos pos) {
        Material type = view.type(pos.x(), pos.y(), pos.z());
        return air(type) || type == Material.VINE && view.own(pos.x(), pos.y(), pos.z());
    }

    /** Positions in {@code blocks} that already hold the given material in the plan (Core's own cocoa, a vanilla heart). */
    static List<StructurePos> holding(View view, Collection<StructurePos> blocks, java.util.function.Predicate<Material> kind) {
        List<StructurePos> found = new ArrayList<>();
        for (StructurePos pos : blocks) if (kind.test(view.type(pos.x(), pos.y(), pos.z()))) found.add(pos);
        return found;
    }

    /** Writes the decorations through the growth path's own buffer. */
    interface Writer {
        void put(StructurePos pos, org.bukkit.block.data.BlockData data);

        /** Takes a block the shape planned back out (Core's own cocoa when CustomTrees rolls cocoa itself). */
        void clear(StructurePos pos);
    }

    /** What {@link #decorate} placed. */
    record Placed(List<StructurePos> hearts, List<Pod> pods) {
        static final Placed NONE = new Placed(List.of(), List.of());
    }

    /**
     * Plans and writes hearts (pale oak) or cocoa (jungle) for one tree. {@code blocks} are the positions the tree
     * places; {@code planted} picks the heart chance for trees grown from saplings, otherwise the one for generated
     * trees. A tree that already has a heart gets no other one. With cocoa on, the shape's own pods are taken out and
     * this roll decides alone, so pods never double.
     */
    static Placed decorate(View view, Collection<StructurePos> blocks, Trunk trunk, Material wood, boolean planted,
            Options options, Random random, int guaranteedHearts, Writer writer) {
        if (options == null || wood == null) return Placed.NONE;
        if (paleWood(wood)) {
            if (!holding(view, blocks, TreeExtras::heart).isEmpty()) return Placed.NONE;
            Material material = PaperCompat.CREAKING_HEART;
            List<StructurePos> hearts = hearts(view, blocks, trunk, options.heartPercent(planted), guaranteedHearts,
                    random, material);
            for (StructurePos pos : hearts) writer.put(pos, PaperCompat.hearts().heart(material));
            return new Placed(hearts, List.of());
        }
        if (jungleWood(wood) && options.cocoa()) {
            for (StructurePos pos : holding(view, blocks, m -> m == Material.COCOA)) writer.clear(pos);
            List<Pod> pods = cocoa(view, blocks, trunk, options.cocoaPercent(), options.cocoaPerWidth(), random,
                    Material.COCOA);
            for (Pod pod : pods) {
                org.bukkit.block.data.BlockData data = Material.COCOA.createBlockData();
                if (data instanceof org.bukkit.block.data.type.Cocoa cocoa) {
                    cocoa.setFacing(pod.towardLog());
                    cocoa.setAge(Math.min(pod.age(), cocoa.getMaximumAge()));
                }
                writer.put(pod.pos(), data);
            }
            return new Placed(List.of(), pods);
        }
        return Placed.NONE;
    }

    /** Salt for the decoration random, so the tree shape keeps its own random stream. */
    static long seed(long treeSeed) {
        return treeSeed * 0x9E3779B97F4A7C15L ^ 0x48454152L;
    }
}
