package at.esoren.customtrees;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Axis;
import org.bukkit.Material;

/**
 * Finds the whole tree behind a chopped log: its logs above the cut, the crown (leaves or caps) and attached blocks
 * (vines, cocoa, hanging moss, tree glowstone). Works on a read-only {@link View}, so it runs off the server thread on
 * chunk snapshots, and it is bounded by block count, radius and height (iterative breadth-first, no recursion).
 * <p>
 * Player builds are rejected: a log next to any non-natural block (planks, glass, torches, ...), a lying trunk, a
 * trunk that does not stand on natural ground, or a "tree" without enough natural leaves is not a tree. Leaves count
 * only when they decay naturally ({@code persistent=false}) and are not closer to another tree, or when CustomTrees
 * itself marked them while growing the tree.
 */
final class TimberScanner {
    private TimberScanner() {}

    /** One block as the scanner sees it; {@code marked} = CustomTrees grew or generated this block. */
    record Cell(Material type, Axis axis, boolean persistent, int distance, boolean marked, boolean hanging) {
        Cell(Material type, Axis axis, boolean persistent, int distance, boolean marked) {
            this(type, axis, persistent, distance, marked, false);
        }

        static Cell of(Material type) { return new Cell(type, null, false, 7, false); }
    }

    /** Read-only block access; {@code null} = unknown (not loaded or outside the captured area). */
    interface View {
        Cell at(int x, int y, int z);
    }

    enum Verdict { TREE, NOT_A_LOG, NO_CROWN, FOREIGN_BLOCK, NOT_GROUNDED, LYING_TRUNK, TOO_LARGE, OUTSIDE_VIEW, BUSH }

    /**
     * @param maxRadius  radius of this scan (the first scan is cheap and smaller)
     * @param fullRadius configured maximum ({@code detection.max-radius}). A tree that reaches past {@code maxRadius} but
     *                   stays within {@code fullRadius} asks for a wider view instead of counting as too large.
     */
    record Limits(int maxBlocks, int maxRadius, int maxHeight, int minLeaves, boolean naturalGround, int fullRadius) {
        Limits(int maxBlocks, int maxRadius, int maxHeight, int minLeaves, boolean naturalGround) {
            this(maxBlocks, maxRadius, maxHeight, minLeaves, naturalGround, maxRadius);
        }

        static Limits of(TimberOptions options) {
            return new Limits(options.maxBlocks(), options.maxRadius(), options.maxHeight(), options.minLeaves(),
                    options.naturalGround());
        }

        /** Beyond this scan's radius but inside the configured one: the caller should scan wider. */
        boolean widerViewHelps(int x, int z, int ox, int oz) {
            int dx = Math.abs(x - ox), dz = Math.abs(z - oz);
            return (dx > maxRadius || dz > maxRadius) && dx <= fullRadius && dz <= fullRadius;
        }
    }

    /**
     * Result of a scan. Positions are packed with {@link #pack}. {@code slice} is the trunk cross-section at the cut
     * height {@code cutY}; the tree pivots around ({@code pivotX}, {@code cutY}, {@code pivotZ}).
     */
    record Result(Verdict verdict, String family, List<Long> logs, List<Long> crown, List<Long> attachments,
            List<Long> slice, int cutY, double pivotX, double pivotZ, int markedBlocks,
            TimberOptions.SizeClass size) {
        static Result rejected(Verdict verdict) {
            return new Result(verdict, null, List.of(), List.of(), List.of(), List.of(), 0, 0, 0, 0,
                    TimberOptions.SizeClass.SMALL);
        }
        boolean tree() { return verdict == Verdict.TREE; }
        int blocks() { return logs.size() + crown.size() + attachments.size(); }
    }

    static final int ROOT_DEPTH = 16, SLICE_LIMIT = 1024, LEAF_REACH = 7, MARKED_LEAF_REACH = 12, CAP_REACH = 48,
            ATTACHMENT_LIMIT = 8192, BASE_SEARCH_LIMIT = 4096;

    // ---- packed positions (same layout as Minecraft's BlockPos#asLong) ----

    static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }
    static int x(long packed) { return (int) (packed >> 38); }
    static int y(long packed) { return (int) (packed << 52 >> 52); }
    static int z(long packed) { return (int) (packed << 26 >> 38); }
    private static long column(int x, int z) { return pack(x, 0, z); }

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    /**
     * All 26 neighbours: cap blocks of huge mushrooms and fungi also hang together at edges and corners (a fungus hat
     * widens in steps, a mushroom cap's walls meet its top diagonally); with faces only such blocks stayed floating
     * (9 wart blocks after felling a crimson fungus, second 1.52.0 run).
     */
    private static final int[][] AROUND;
    static {
        java.util.List<int[]> around = new java.util.ArrayList<>();
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++)
            if (dx != 0 || dy != 0 || dz != 0) around.add(new int[] {dx, dy, dz});
        AROUND = around.toArray(new int[0][]);
    }

    /**
     * Scans the tree of the log at the origin. With {@link TimberOptions.Trigger#FIRST_LOG} the cut is the trunk base
     * (the whole tree comes down); with {@link TimberOptions.Trigger#PERCENT} the cut is the chopped height and the
     * stump below stays.
     */
    static Result scan(View view, int ox, int oy, int oz, TimberOptions.Trigger trigger, Limits limits) {
        Cell origin = view.at(ox, oy, oz);
        String family = origin == null ? null : TimberBlocks.family(origin.type());
        if (family == null) return Result.rejected(Verdict.NOT_A_LOG);

        int baseX = ox, baseY = oy, baseZ = oz;
        boolean grounded;
        if (trigger == TimberOptions.Trigger.FIRST_LOG) {
            long base = findBase(view, family, ox, oy, oz, limits);
            if (base == Long.MIN_VALUE) return Result.rejected(Verdict.OUTSIDE_VIEW);
            baseX = x(base); baseY = y(base); baseZ = z(base);
        }
        int cutY = baseY;

        // Trunk cross-section at the cut height (8-connected).
        List<Long> slice = new ArrayList<>();
        Set<Long> sliceColumns = new HashSet<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        Set<Long> seen = new HashSet<>();
        long start = pack(baseX, cutY, baseZ);
        queue.add(start); seen.add(start);
        while (!queue.isEmpty()) {
            long p = queue.poll();
            slice.add(p);
            sliceColumns.add(column(x(p), z(p)));
            if (slice.size() > SLICE_LIMIT) return Result.rejected(Verdict.TOO_LARGE);
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                int nx = x(p) + dx, nz = z(p) + dz;
                long n = pack(nx, cutY, nz);
                if (seen.contains(n)) continue;
                Cell cell = view.at(nx, cutY, nz);
                if (Math.abs(nx - ox) > limits.maxRadius() || Math.abs(nz - oz) > limits.maxRadius()) {
                    if (cell != null && family.equals(TimberBlocks.family(cell.type())) && limits.widerViewHelps(nx, nz, ox, oz))
                        return Result.rejected(Verdict.OUTSIDE_VIEW);
                    continue;
                }
                if (cell != null && family.equals(TimberBlocks.family(cell.type()))) { seen.add(n); queue.add(n); }
            }
        }

        // A lying trunk (most of the cross-section sideways logs) is a build, not a tree.
        int lying = 0, directional = 0, markedBlocks = 0;
        for (long p : slice) {
            Cell cell = view.at(x(p), y(p), z(p));
            if (cell == null) continue;
            if (cell.marked()) markedBlocks++;
            if (TimberBlocks.directional(cell.type()) && cell.axis() != null) {
                directional++;
                if (cell.axis() != Axis.Y) lying++;
            }
        }
        if (directional > 0 && lying * 2 > directional) return Result.rejected(Verdict.LYING_TRUNK);

        // The trunk must stand on natural ground (through its stump and roots), unless CustomTrees grew it.
        grounded = markedBlocks > 0 || !limits.naturalGround();
        for (int i = 0; i < slice.size() && !grounded; i++) {
            long p = slice.get(i);
            int y = cutY - 1;
            Cell below = view.at(x(p), y, z(p));
            for (int steps = 0; below != null && TimberBlocks.trunk(family, below.type()) && steps < 64; steps++) {
                below = view.at(x(p), --y, z(p));
            }
            if (below != null && TimberBlocks.ground(below.type())) grounded = true;
        }
        if (!grounded) return Result.rejected(Verdict.NOT_GROUNDED);

        // Logs: everything connected above the cut, plus visible logs below it outside the trunk columns (low or
        // drooping branches, prop and buttress roots), but never the stump or roots buried in the ground.
        List<Long> logs = new ArrayList<>(slice);
        Set<Long> logSet = new HashSet<>(slice);
        queue.clear();
        queue.addAll(slice);
        while (!queue.isEmpty()) {
            long p = queue.poll();
            int px = x(p), py = y(p), pz = z(p);
            for (int[] face : FACES) {
                Cell neighbour = view.at(px + face[0], py + face[1], pz + face[2]);
                if (neighbour != null && !TimberBlocks.natural(neighbour.type())) return Result.rejected(Verdict.FOREIGN_BLOCK);
            }
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dy == 0 && dz == 0) continue;
                int nx = px + dx, ny = py + dy, nz = pz + dz;
                long n = pack(nx, ny, nz);
                if (logSet.contains(n)) continue;
                Cell cell = view.at(nx, ny, nz);
                if (cell == null) {
                    if (ny >= cutY && withinBounds(nx, ny, nz, ox, oz, cutY, limits)) return Result.rejected(Verdict.OUTSIDE_VIEW);
                    continue;
                }
                if (!TimberBlocks.trunk(family, cell.type())) continue;
                if (ny < cutY && (ny < cutY - ROOT_DEPTH || sliceColumns.contains(column(nx, nz)) || !exposed(view, nx, ny, nz))) continue;
                if (!withinBounds(nx, ny, nz, ox, oz, cutY, limits)) {
                    boolean heightOk = ny - cutY <= limits.maxHeight() && ny >= cutY - ROOT_DEPTH;
                    return Result.rejected(heightOk && limits.widerViewHelps(nx, nz, ox, oz) ? Verdict.OUTSIDE_VIEW : Verdict.TOO_LARGE);
                }
                logSet.add(n);
                logs.add(n);
                if (cell.marked()) markedBlocks++;
                if (logs.size() > limits.maxBlocks()) return Result.rejected(Verdict.TOO_LARGE);
                queue.add(n);
            }
        }

        // A bush (vanilla jungle bush, CustomTrees ground cover, a stump with a few logs) is no tree: fewer than
        // MIN_TREE_LOGS logs standing right on the ground break like any block (1.51.0).
        if (logs.size() < GeneratedTreeScanner.MIN_TREE_LOGS && onGround(view, slice, family, cutY)) return Result.rejected(Verdict.BUSH);

        // Crown: leaves by their decay distance, caps by connection.
        List<Long> crown = new ArrayList<>();
        Set<Long> crownSet = new HashSet<>();
        Map<Long, Integer> depth = new HashMap<>();
        boolean caps = TimberBlocks.capFamily(family);
        int markedLogs = markedBlocks;
        for (int round = 0; ; round++) {
        crown = new ArrayList<>();
        crownSet = new HashSet<>();
        depth = new HashMap<>();
        markedBlocks = markedLogs;
        ArrayDeque<Long> frontier = new ArrayDeque<>(logs);
        for (long p : logs) depth.put(p, 0);
        Set<Long> twigSeeds = new HashSet<>();
        while (!frontier.isEmpty()) {
            long p = frontier.poll();
            int d = depth.get(p) + 1;
            for (int[] face : caps ? AROUND : FACES) {
                int nx = x(p) + face[0], ny = y(p) + face[1], nz = z(p) + face[2];
                long n = pack(nx, ny, nz);
                if (depth.containsKey(n)) continue;
                Cell cell = view.at(nx, ny, nz);
                if (cell == null || ny < cutY - ROOT_DEPTH) continue;
                if (Math.abs(nx - ox) > limits.maxRadius() + LEAF_REACH || Math.abs(nz - oz) > limits.maxRadius() + LEAF_REACH
                        || ny - cutY > limits.maxHeight() + LEAF_REACH) continue;
                boolean take;
                if (caps) {
                    take = TimberBlocks.capOf(cell.type(), family) && d <= CAP_REACH;
                } else if (TimberBlocks.leaves(cell.type())) {
                    take = cell.marked() ? d <= MARKED_LEAF_REACH
                            : !cell.persistent() && d <= LEAF_REACH && cell.distance() >= Math.min(d, 7);
                } else {
                    take = false;
                    if (round == 0 && d > 1 && (cell.marked() || markedLogs > 0) && TimberBlocks.trunk(family, cell.type()) && !logSet.contains(n)) twigSeeds.add(n);
                }
                if (!take) continue;
                depth.put(n, d);
                crown.add(n);
                crownSet.add(n);
                if (cell.marked()) markedBlocks++;
                if (logs.size() + crown.size() > limits.maxBlocks()) return Result.rejected(Verdict.TOO_LARGE);
                frontier.add(n);
            }
        }
        // Twigs (1.52.0): the world forms CustomTrees grows can carry short pieces of wood inside the crown that touch
        // the tree only through leaves. They are part of this tree (CustomTrees marked them) and hang in the air: before,
        // they stayed floating after a fell (a 5x5 mangrove world form kept 97 logs high in the air) and, counted as
        // other wood, held the leaves around them. Taken once, then the crown is worked out again.
        if (round > 0 || twigSeeds.isEmpty()) break;
        List<Long> twigs = floatingTwigs(view, family, twigSeeds, logSet, cutY);
        if (twigs.isEmpty()) break;
        for (long t : twigs) {
            logs.add(t);
            logSet.add(t);
            Cell c = view.at(x(t), y(t), z(t));
            if (c != null && c.marked()) markedLogs++;
        }
        if (logs.size() > limits.maxBlocks()) return Result.rejected(Verdict.TOO_LARGE);
        }
        if (!caps) {
            // A leaf belongs to this tree only when it is strictly closer (through leaves) to this tree's wood than to
            // the wood of any other tree; leaves of a neighbour and leaves halfway between two trunks stay standing.
            Map<Long, Integer> foreign = foreignDepth(view, crownSet, logSet, sliceColumns, family, cutY);
            if (!foreign.isEmpty()) {
                List<Long> own = new ArrayList<>(crown.size());
                for (long p : crown) {
                    Integer other = foreign.get(p);
                    if (other == null || depth.get(p) < other) own.add(p);
                }
                if (own.size() != crown.size()) {
                    markedBlocks = 0;
                    for (long p : logs) { Cell c = view.at(x(p), y(p), z(p)); if (c != null && c.marked()) markedBlocks++; }
                    crown = own;
                    crownSet = new HashSet<>(own);
                    for (long p : own) { Cell c = view.at(x(p), y(p), z(p)); if (c != null && c.marked()) markedBlocks++; }
                }
            }
        }
        if (crown.size() < limits.minLeaves()) return Result.rejected(Verdict.NO_CROWN);

        // Roots (1.52.0): the arching roots a mangrove stands on belong to it. Before, they counted only as ground, so
        // every fell left the whole root cage standing in the swamp. Only when the cut is the trunk base (no stump of
        // this tree below it), and only the roots strictly closer (through roots) to this tree's wood than to a
        // neighbour's: interlocked roots of the next mangrove stay with it, ties stay too.
        List<Long> roots = rootsOf(view, family, logSet, slice, cutY, ox, oz, limits);
        if (roots == null) return Result.rejected(Verdict.OUTSIDE_VIEW);
        Set<Long> rootSet = new HashSet<>(roots);

        // Attached blocks: vines, cocoa, hanging moss, snow on top, glowstone CustomTrees grew into the crown, hanging
        // propagules under the leaves and moss carpets lying on the roots. Below the cut only what hangs on blocks that
        // go anyway (mangrove crowns and their vines reach below the lowest log, which stands high on the roots).
        List<Long> attachments = new ArrayList<>(roots);
        Set<Long> attachmentSet = new HashSet<>(roots);
        ArrayDeque<Long> hanging = new ArrayDeque<>();
        hanging.addAll(logs);
        hanging.addAll(crown);
        hanging.addAll(roots);
        while (!hanging.isEmpty() && attachments.size() < ATTACHMENT_LIMIT) {
            long p = hanging.poll();
            boolean fromRoot = rootSet.contains(p);
            boolean fromLeaf = crownSet.contains(p);
            for (int[] face : FACES) {
                int nx = x(p) + face[0], ny = y(p) + face[1], nz = z(p) + face[2];
                long n = pack(nx, ny, nz);
                if (attachmentSet.contains(n) || logSet.contains(n) || crownSet.contains(n)) continue;
                if (ny < cutY && !fromRoot && !fromLeaf && !attachmentSet.contains(p) && y(p) >= cutY) continue;
                Cell cell = view.at(nx, ny, nz);
                if (cell == null) continue;
                Material type = cell.type();
                boolean take = type == Material.GLOWSTONE ? cell.marked()
                        : type == Material.SNOW ? face[1] == 1
                        : type == Material.MANGROVE_PROPAGULE ? face[1] == -1 && cell.hanging() && (fromLeaf || attachmentSet.contains(p))
                        : TimberBlocks.carpet(type) ? face[1] == 1 && (fromRoot || logSet.contains(p))
                        : TimberBlocks.attachment(type);
                if (!take) continue;
                attachmentSet.add(n);
                attachments.add(n);
                hanging.add(n);
            }
        }

        double sx = 0, sz = 0;
        for (long p : slice) { sx += x(p) + 0.5; sz += z(p) + 0.5; }
        int total = logs.size() + crown.size() + attachments.size();
        return new Result(Verdict.TREE, family, List.copyOf(logs), List.copyOf(crown), List.copyOf(attachments),
                List.copyOf(slice), cutY, sx / slice.size(), sz / slice.size(), markedBlocks,
                TimberOptions.SizeClass.of(slice.size(), total));
    }

    /** Largest piece of wood inside a crown that counts as a twig of the tree, and all twigs of one tree together. */
    static final int TWIG_LIMIT = 256, TWIGS_LIMIT = 8192;

    /**
     * The wood groups (26-neighbourhood, same family) of the seeds that hang in the crown: no block of a group stands
     * on ground, none is below the cut and none is unknown. Groups that stand on something are other trees or builds.
     */
    static List<Long> floatingTwigs(View view, String family, Set<Long> seeds, Set<Long> logs, int cutY) {
        List<Long> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>(), rejected = new HashSet<>();
        for (long seed : seeds) {
            if (seen.contains(seed) || out.size() > TWIGS_LIMIT) continue;
            List<Long> group = new ArrayList<>();
            ArrayDeque<Long> queue = new ArrayDeque<>();
            queue.add(seed); seen.add(seed);
            boolean floating = true;
            while (!queue.isEmpty() && floating) {
                long p = queue.poll();
                group.add(p);
                if (group.size() > TWIG_LIMIT || y(p) < cutY) { floating = false; break; }
                Cell below = view.at(x(p), y(p) - 1, z(p));
                if (below == null || TimberBlocks.ground(below.type())) { floating = false; break; }
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                    long n = pack(x(p) + dx, y(p) + dy, z(p) + dz);
                    if (rejected.contains(n)) { floating = false; continue; }
                    if (seen.contains(n) || logs.contains(n)) continue;
                    Cell cell = view.at(x(n), y(n), z(n));
                    if (cell == null) { floating = false; continue; }
                    if (TimberBlocks.trunk(family, cell.type())) { seen.add(n); queue.add(n); }
                }
            }
            if (floating) out.addAll(group);
            else { rejected.addAll(group); rejected.addAll(queue); }
        }
        return out;
    }

    /** Upper bound of root blocks looked at for one tree (a 5x5 mangrove colossus has about 1,500). */
    static final int ROOT_LIMIT = 8192;

    /**
     * The roots of this tree (packed positions, see {@link #scan}): root blocks of the family ({@link TimberBlocks#rootOf})
     * reached through roots from this tree's logs, that are strictly closer (26-neighbourhood steps through roots) to
     * this tree's wood than to any other wood. Empty when the cut is above a stump of this tree.
     */
    static List<Long> rootsOf(View view, String family, Set<Long> logs, List<Long> slice, int cutY, int ox, int oz, Limits limits) {
        if (!TimberBlocks.hasRoots(family)) return List.of();
        for (long p : slice) {
            Cell below = view.at(x(p), cutY - 1, z(p));
            if (below == null || TimberBlocks.trunk(family, below.type())) return List.of();
        }
        // 1. The connected root mass touching this tree's wood, and every other piece of wood touching that mass.
        Map<Long, Integer> owner = new HashMap<>();   // 0 = this tree, 1 = other wood, -1 = tie
        Map<Long, Integer> dist = new HashMap<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        Set<Long> mass = new HashSet<>();
        ArrayDeque<Long> walk = new ArrayDeque<>();
        for (long p : logs) {
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                long n = pack(x(p) + dx, y(p) + dy, z(p) + dz);
                if (mass.contains(n)) continue;
                Cell cell = view.at(x(n), y(n), z(n));
                if (cell != null && TimberBlocks.rootOf(cell.type(), family) && inReach(n, ox, oz, cutY, limits)) { mass.add(n); walk.add(n); }
            }
        }
        Set<Long> foreign = new HashSet<>();
        while (!walk.isEmpty() && mass.size() < ROOT_LIMIT) {
            long p = walk.poll();
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dy == 0 && dz == 0) continue;
                long n = pack(x(p) + dx, y(p) + dy, z(p) + dz);
                if (mass.contains(n) || logs.contains(n)) continue;
                Cell cell = view.at(x(n), y(n), z(n));
                if (cell == null) {
                    if (limits.maxRadius() < limits.fullRadius() && limits.widerViewHelps(x(n), z(n), ox, oz)) return null;
                    continue;
                }
                if (TimberBlocks.rootOf(cell.type(), family)) {
                    if (inReach(n, ox, oz, cutY, limits)) { mass.add(n); walk.add(n); }
                    else if (limits.maxRadius() < limits.fullRadius() && limits.widerViewHelps(x(n), z(n), ox, oz)) return null;
                } else if (woodForLeaves(cell.type())) foreign.add(n);
            }
        }
        if (mass.isEmpty()) return List.of();
        for (long p : logs) { owner.put(p, 0); dist.put(p, 0); queue.add(p); }
        for (long p : foreign) { owner.put(p, 1); dist.put(p, 0); queue.add(p); }
        // 2. Nearest wood for every root of the mass (multi-source breadth-first; equal distance from both = tie).
        while (!queue.isEmpty()) {
            long p = queue.poll();
            int d = dist.get(p) + 1, o = owner.get(p);
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                long n = pack(x(p) + dx, y(p) + dy, z(p) + dz);
                if (!mass.contains(n)) continue;
                Integer old = dist.get(n);
                if (old == null) { dist.put(n, d); owner.put(n, o); queue.add(n); }
                else if (old == d && owner.get(n) != o) owner.put(n, -1);
            }
        }
        List<Long> own = new ArrayList<>();
        for (long p : mass) if (owner.getOrDefault(p, -1) == 0) own.add(p);
        own.sort(null);
        return own;
    }

    private static boolean inReach(long p, int ox, int oz, int cutY, Limits limits) {
        return Math.abs(x(p) - ox) <= limits.maxRadius() && Math.abs(z(p) - oz) <= limits.maxRadius()
                && y(p) >= cutY - ROOT_DEPTH && y(p) - cutY <= limits.maxHeight();
    }

    /** Upper bound of leaf cells looked at around a crown when searching for neighbouring trees. */
    static final int NEIGHBOUR_SEARCH_LIMIT = 200_000;

    /**
     * Distance through leaves (as vanilla counts leaf distance: face steps, leaves only) from the wood of OTHER trees to
     * each crown leaf, for crown leaves another tree reaches within {@link #MARKED_LEAF_REACH}. Other trees are any logs
     * next to the leaves around the crown that are not this tree's logs (the stump below the cut counts as this tree).
     * Pure, off the server thread.
     */
    static Map<Long, Integer> foreignDepth(View view, Set<Long> crown, Set<Long> logs, Set<Long> trunkColumns,
            String family, int cutY) {
        int reach = MARKED_LEAF_REACH;
        // 1. Leaves within reach of the crown (the crown included): any shorter path from other wood runs through them.
        Map<Long, Integer> around = new HashMap<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        for (long p : crown) { around.put(p, 0); queue.add(p); }
        Set<Long> seeds = new HashSet<>();
        while (!queue.isEmpty() && around.size() < NEIGHBOUR_SEARCH_LIMIT) {
            long p = queue.poll();
            int d = around.get(p);
            for (int[] face : FACES) {
                int nx = x(p) + face[0], ny = y(p) + face[1], nz = z(p) + face[2];
                long n = pack(nx, ny, nz);
                if (around.containsKey(n) || logs.contains(n)) continue;
                Cell cell = view.at(nx, ny, nz);
                if (cell == null) continue;
                if (TimberBlocks.leaves(cell.type())) {
                    if (d < reach) { around.put(n, d + 1); queue.add(n); }
                } else if (woodForLeaves(cell.type())
                        && !(ny < cutY && trunkColumns.contains(column(nx, nz)) && TimberBlocks.trunk(family, cell.type()))) {
                    seeds.add(n);
                }
            }
        }
        if (seeds.isEmpty()) return Map.of();
        // 2. Distance from the other wood through those leaves.
        Map<Long, Integer> dist = new HashMap<>();
        queue.clear();
        for (long s : seeds) { dist.put(s, 0); queue.add(s); }
        while (!queue.isEmpty()) {
            long p = queue.poll();
            int d = dist.get(p) + 1;
            if (d > reach) continue;
            for (int[] face : FACES) {
                long n = pack(x(p) + face[0], y(p) + face[1], z(p) + face[2]);
                if (!around.containsKey(n) || dist.containsKey(n)) continue;
                dist.put(n, d);
                queue.add(n);
            }
        }
        for (long s : seeds) dist.remove(s);
        dist.keySet().retainAll(crown);
        return dist;
    }

    /** Blocks vanilla leaves count as wood for their distance (logs, wood, stems, hyphae, also stripped). */
    static boolean woodForLeaves(Material material) {
        if (material == null) return false;
        String name = material.name();
        return !name.startsWith("LEGACY_") && (name.endsWith("_LOG") || name.endsWith("_WOOD") || name.endsWith("_STEM")
                || name.endsWith("_HYPHAE"));
    }

    private static boolean withinBounds(int x, int y, int z, int ox, int oz, int cutY, Limits limits) {
        return Math.abs(x - ox) <= limits.maxRadius() && Math.abs(z - oz) <= limits.maxRadius()
                && y - cutY <= limits.maxHeight() && y >= cutY - ROOT_DEPTH;
    }

    /** A log with air, leaves or plants on one face (above ground); buried roots have none. */
    /** No log of the family under the cut slice: the logs found are all there is of this plant above the ground. */
    private static boolean onGround(View view, List<Long> slice, String family, int cutY) {
        for (long p : slice) {
            Cell below = view.at(x(p), cutY - 1, z(p));
            if (below == null || TimberBlocks.trunk(family, below.type())) return false;
        }
        return true;
    }

    private static boolean exposed(View view, int x, int y, int z) {
        for (int[] face : FACES) {
            Cell cell = view.at(x + face[0], y + face[1], z + face[2]);
            if (cell != null && TimberBlocks.open(cell.type())) return true;
        }
        return false;
    }

    /**
     * Trunk base for a first-log fell: straight down from the chopped log while the trunk continues; if that column
     * does not end on ground (the chopped log was a branch), the lowest connected log that stands on ground. Returns
     * {@code Long.MIN_VALUE} when the search needs blocks outside the view.
     */
    static long findBase(View view, String family, int ox, int oy, int oz, Limits limits) {
        int y = oy;
        for (int steps = 0; steps < limits.maxHeight(); steps++) {
            Cell below = view.at(ox, y - 1, oz);
            if (below == null) return Long.MIN_VALUE;
            if (!TimberBlocks.trunk(family, below.type())) break;
            y--;
        }
        Cell under = view.at(ox, y - 1, oz);
        if (under != null && TimberBlocks.ground(under.type())) return pack(ox, y, oz);
        // The chopped log is a branch or hangs in the air: look for the lowest log of the tree on the ground.
        ArrayDeque<Long> queue = new ArrayDeque<>();
        Set<Long> seen = new HashSet<>();
        long start = pack(ox, oy, oz);
        queue.add(start); seen.add(start);
        long best = Long.MIN_VALUE, lowest = pack(ox, y, oz);
        int bestY = Integer.MAX_VALUE;
        while (!queue.isEmpty() && seen.size() < BASE_SEARCH_LIMIT) {
            long p = queue.poll();
            int px = x(p), py = y(p), pz = z(p);
            Cell floor = view.at(px, py - 1, pz);
            if (floor != null && TimberBlocks.ground(floor.type()) && py < bestY) { best = p; bestY = py; }
            if (py < y(lowest)) lowest = p;
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                int nx = px + dx, ny = py + dy, nz = pz + dz;
                if (Math.abs(nx - ox) > limits.maxRadius() || Math.abs(nz - oz) > limits.maxRadius() || oy - ny > limits.maxHeight()) continue;
                long n = pack(nx, ny, nz);
                if (seen.contains(n)) continue;
                Cell cell = view.at(nx, ny, nz);
                if (cell != null && TimberBlocks.trunk(family, cell.type())) { seen.add(n); queue.add(n); }
            }
        }
        return best != Long.MIN_VALUE ? best : lowest;
    }
}
