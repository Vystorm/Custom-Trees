package at.esoren.customtrees;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The planned blocks of one master tree (1.53.0): the generator's grid after the crown rule, the limits and the rune
 * pass, packed into one {@code long} per block (8 bytes; 750,000 blocks hold 6 MB). Blocks are relative to the trunk
 * axis (the square's middle block) at the planting level. {@link #ordered} sorts them for placement: chunk by chunk,
 * spiralling out from the trunk, each chunk bottom-up, so only a few chunks need to be loaded at a time. Pure.
 */
final class MasterPlan {
    /** Packing: kind 6 bits, extra 8 bits, y + 64 12 bits, z + 1024 11 bits, x + 1024 11 bits. */
    static long pack(int x, int y, int z, int kind, int extra) {
        return ((long) (x + 1024) << 37) | ((long) (z + 1024) << 26) | ((long) (y + 64) << 14) | ((long) extra << 6) | kind;
    }
    static int x(long b) { return (int) ((b >>> 37) & 0x7FF) - 1024; }
    static int z(long b) { return (int) ((b >>> 26) & 0x7FF) - 1024; }
    static int y(long b) { return (int) ((b >>> 14) & 0xFFF) - 64; }
    static int extra(long b) { return (int) ((b >>> 6) & 0xFF); }
    static int kind(long b) { return (int) (b & 0x3F); }

    /** Vine faces in {@link #extra}: north, east, south, west, up. */
    static final int NORTH = 1, EAST = 2, SOUTH = 4, WEST = 8, UP = 16;

    /** Why a tree cannot grow: a language key and its placeholders. */
    record Refusal(String key, Object... args) {}

    record Limits(int maxBlocks, int maxCrownRadius, int minHeight) {
        static final Limits DEFAULT = new Limits(750_000, 160, 80);
    }

    /** Planning result: either a plan or a refusal. */
    record Outcome(MasterPlan plan, Refusal refusal) {}

    final MasterRecipe recipe;
    final long seed;
    final int height, radius, depth;
    final double crownRadius, rootReach, rootFactor;
    final long[] blocks;
    final int wood, leaves, decoration, other, clippedTop, thinned;

    private MasterPlan(MasterRecipe recipe, long seed, MasterShape t, long[] blocks, int[] counts) {
        this.recipe = recipe; this.seed = seed; height = t.height; radius = t.radius; depth = t.depth;
        crownRadius = t.crownRadius; rootReach = t.rootReach; rootFactor = t.rootFactor; this.blocks = blocks;
        wood = counts[0]; leaves = counts[1]; decoration = counts[2]; other = counts[3]; clippedTop = t.clippedTop; thinned = t.thinned;
    }

    int size() { return blocks.length; }
    double ratio() { return crownRadius / Math.max(1, rootReach); }

    /** Largest |x| or |z| of any planned block from the axis. */
    int extent() {
        int m = 0;
        for (long b : blocks) m = Math.max(m, Math.max(Math.abs(x(b)), Math.abs(z(b))));
        return m;
    }

    /**
     * Plans one master tree. {@code room} is the free height from the planting level to the build height (or the Nether
     * roof), {@code depth} how far roots may go below the planting level.
     */
    static Outcome plan(MasterRecipe recipe, long seed, int room, int depth, MasterRunes.Burn burn, Limits limits) {
        if (room < limits.minHeight()) return new Outcome(null, new Refusal("master.refused-low", "height", room, "needed", limits.minHeight()));
        int height = room;
        double scale = Math.min(1, height / 255.0);
        double radius = recipe.radius() * scale;
        double rootFactor = 1, crownFactor = 1;
        MasterShape t = null;
        for (int attempt = 0; attempt < 8; attempt++) {
            int r = (int) Math.round(radius * crownFactor);
            t = new MasterShape(recipe, seed, height, r, r / (double) recipe.radius(), burn.facing(), rootFactor, MasterShape.extentFor(r), depth).build();
            if (t.crownRadius > limits.maxCrownRadius()) {
                // narrower crown: the same shape scaled into the cap
                radius = radius * limits.maxCrownRadius() / t.crownRadius * .97;
                crownFactor = 1;
                continue;
            }
            if (t.crownRadius >= 1.33 * t.rootReach) break;
            // the crown rule: shorten the roots first, then widen the crown
            if (rootFactor > .55) rootFactor *= .8;
            else if (crownFactor < 1.4 && radius * crownFactor * 1.15 * 1.3 < limits.maxCrownRadius()) crownFactor *= 1.15;
            else break;
        }
        if (t.crownRadius > limits.maxCrownRadius())
            return new Outcome(null, new Refusal("master.refused-wide", "radius", (int) Math.round(t.crownRadius), "max", limits.maxCrownRadius()));
        if (t.crownRadius < 1.33 * t.rootReach)
            return new Outcome(null, new Refusal("master.refused-rule", "crown", (int) Math.round(t.crownRadius), "roots", (int) Math.round(t.rootReach)));
        MasterRunes.burn(t, burn, new Random(seed ^ 0x52554E45L));
        thin(t, limits.maxBlocks());
        int[] counts = new int[4];
        long[] packed = pack(t, counts);
        if (packed.length > limits.maxBlocks())
            return new Outcome(null, new Refusal("master.refused-blocks", "blocks", packed.length, "max", limits.maxBlocks()));
        return new Outcome(new MasterPlan(recipe, seed, t, packed, counts), null);
    }

    /**
     * Over the block limit (a tall world stretches the crown): leaves go in noise-shaped patches, sky holes through the
     * crown, until the tree fits with 3 % to spare. Wood, the outline and the height stay as planned.
     */
    static void thin(MasterShape t, int maxBlocks) {
        int n = 0, leaves = 0;
        for (byte b : t.grid) { if (b != MasterGrid.EMPTY) n++; if (MasterGrid.leaves(b)) leaves++; }
        int remove = n - (int) (maxBlocks * .97);
        if (remove <= 0 || leaves == 0) return;
        if (remove >= leaves) remove = leaves;
        float[] values = new float[leaves];
        int i = 0;
        for (int y = 0; y < t.height; y++) for (int x = -t.extent; x < t.extent; x++) for (int z = -t.extent; z < t.extent; z++)
            if (MasterGrid.leaves(t.grid[t.index(x, y, z)])) values[i++] = (float) t.noise(x * .09, y * .09, z * .09, 211);
        float[] sorted = values.clone();
        java.util.Arrays.sort(sorted);
        float cut = sorted[Math.min(sorted.length - 1, remove)];
        for (int y = 0; y < t.height; y++) for (int x = -t.extent; x < t.extent; x++) for (int z = -t.extent; z < t.extent; z++) {
            int k = t.index(x, y, z);
            if (MasterGrid.leaves(t.grid[k]) && t.noise(x * .09, y * .09, z * .09, 211) < cut) t.grid[k] = MasterGrid.EMPTY;
        }
        t.thinned = remove;
    }

    private static long[] pack(MasterShape t, int[] counts) {
        int n = 0;
        for (byte b : t.grid) if (b != MasterGrid.EMPTY) n++;
        // the 25x25 square itself: every plant goes, also where no block of the tree stands (kind EMPTY = air)
        int square = 0;
        for (int x = -MasterTrees.HALF; x <= MasterTrees.HALF; x++) for (int z = -MasterTrees.HALF; z <= MasterTrees.HALF; z++)
            if (t.at(x, 0, z) == MasterGrid.EMPTY) square++;
        long[] out = new long[n + square];
        int i = 0;
        for (int x = -MasterTrees.HALF; x <= MasterTrees.HALF; x++) for (int z = -MasterTrees.HALF; z <= MasterTrees.HALF; z++)
            if (t.at(x, 0, z) == MasterGrid.EMPTY) out[i++] = pack(x, 0, z, MasterGrid.EMPTY, 0);
        for (int y = -t.depth; y < t.height; y++) for (int x = -t.extent; x < t.extent; x++) for (int z = -t.extent; z < t.extent; z++) {
            byte b = t.grid[t.index(x, y, z)];
            if (b == MasterGrid.EMPTY) continue;
            out[i++] = pack(x, y, z, b, extra(t, x, y, z, b));
            if (MasterGrid.wood(b) || b == MasterGrid.FALLEN) counts[0]++;
            else if (MasterGrid.leaves(b) || b == MasterGrid.SPOT || b == MasterGrid.LIGHT) counts[1]++;
            else if (MasterGrid.decoration(b)) counts[2]++;
            else counts[3]++;
        }
        return out;
    }

    /** Block state hints the grid knows: vine faces, cocoa facing, hanging tips, berries, petal amount. */
    private static int extra(MasterShape t, int x, int y, int z, byte b) {
        switch (b) {
            case MasterGrid.VINE -> {
                int tip = t.at(x, y - 1, z) != MasterGrid.VINE ? 32 : 0;
                for (int yy = y; t.at(x, yy, z) == MasterGrid.VINE; yy++) {
                    int f = 0;
                    if (solid(t.at(x, yy, z - 1))) f |= NORTH;
                    if (solid(t.at(x + 1, yy, z))) f |= EAST;
                    if (solid(t.at(x, yy, z + 1))) f |= SOUTH;
                    if (solid(t.at(x - 1, yy, z))) f |= WEST;
                    if (f != 0) return f | tip;
                    if (solid(t.at(x, yy + 1, z))) return UP | tip; // a hanging curtain: every vine of the column hangs from above
                }
                return tip;
            }
            case MasterGrid.COCOA -> {
                if (MasterGrid.wood(t.at(x, y, z - 1))) return 1;      // log to the north
                if (MasterGrid.wood(t.at(x + 1, y, z))) return 2;
                if (MasterGrid.wood(t.at(x, y, z + 1))) return 3;
                return 4;
            }
            case MasterGrid.HANG, MasterGrid.GLOWV, MasterGrid.UPVINE -> {
                // 1 = tip of the strand (no strand block beyond it), 2 = berries
                int tip = b == MasterGrid.UPVINE ? (t.at(x, y + 1, z) != b ? 1 : 0) : (t.at(x, y - 1, z) != b ? 1 : 0);
                return tip | (b == MasterGrid.GLOWV && t.hash(x, y, z, 190) < .35 ? 2 : 0);
            }
            case MasterGrid.PETAL -> { return (int) (t.hash(x, y, z, 191) * 4) | ((int) (t.hash(x, y, z, 192) * 4) << 2); }
            default -> { return 0; }
        }
    }

    private static boolean solid(byte b) {
        return MasterGrid.wood(b) || MasterGrid.leaves(b) || MasterGrid.decoration(b) || b == MasterGrid.FALLEN;
    }

    /**
     * The blocks in placement order for a tree whose axis stands at world {@code (cx, cz)}: chunk after chunk from the
     * trunk outward (rings of chunks, each ring around the compass), every chunk bottom-up. Also returns the chunk of
     * every run boundary through {@link Order#chunkStarts}.
     */
    Order ordered(int cx, int cz) {
        Map<Long, Integer> count = new HashMap<>();
        for (long b : blocks) count.merge(chunkKey(cx + x(b), cz + z(b)), 1, Integer::sum);
        List<Long> chunks = new ArrayList<>(count.keySet());
        int ccx = cx >> 4, ccz = cz >> 4;
        chunks.sort(Comparator.<Long>comparingInt(k -> Math.max(Math.abs(chunkX(k) - ccx), Math.abs(chunkZ(k) - ccz)))
                .thenComparingDouble(k -> Math.atan2(chunkZ(k) - ccz, chunkX(k) - ccx))
                .thenComparingLong(k -> k));
        Map<Long, Integer> rank = new HashMap<>();
        for (int i = 0; i < chunks.size(); i++) rank.put(chunks.get(i), i);
        long[] keys = new long[blocks.length];
        for (int i = 0; i < blocks.length; i++) {
            long b = blocks[i];
            keys[i] = ((long) rank.get(chunkKey(cx + x(b), cz + z(b))) << 44) | ((long) (y(b) + 64) << 32) | i;
        }
        Arrays.sort(keys);
        long[] out = new long[blocks.length];
        int[] starts = new int[chunks.size() + 1];
        int chunk = -1;
        for (int i = 0; i < keys.length; i++) {
            out[i] = blocks[(int) (keys[i] & 0xFFFFFFFFL)];
            int r = (int) (keys[i] >>> 44);
            while (chunk < r) starts[++chunk] = i;
        }
        while (chunk < chunks.size()) starts[++chunk] = blocks.length;
        long[] list = new long[chunks.size()];
        for (int i = 0; i < list.length; i++) list[i] = chunks.get(i);
        return new Order(out, list, starts);
    }

    /** Placement order: {@code blocks} sorted, {@code chunks[i]} holds blocks {@code starts[i]} to {@code starts[i + 1] - 1}. */
    record Order(long[] blocks, long[] chunks, int[] starts) {
        int chunkOf(int index) {
            int lo = 0, hi = chunks.length - 1;
            while (lo < hi) { int mid = (lo + hi + 1) >>> 1; if (starts[mid] <= index) lo = mid; else hi = mid - 1; }
            return lo;
        }
    }

    static long chunkKey(int x, int z) { return ((long) (x >> 4) << 32) | ((z >> 4) & 0xFFFFFFFFL); }
    static int chunkX(long key) { return (int) (key >> 32); }
    static int chunkZ(long key) { return (int) key; }
}
