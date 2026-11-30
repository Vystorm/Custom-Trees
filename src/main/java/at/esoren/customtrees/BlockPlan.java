package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;
import org.bukkit.Axis;
import org.bukkit.block.BlockFace;

/**
 * A small structure planned in memory before anything is written (forest forms of replaced trees, bushes of the ground
 * cover). Cells are logs (with axis), leaves (with their decay distance worked out by {@link #finish}) or vines (with
 * the face they hang on). Pure: tests check the shape without a server.
 */
final class BlockPlan {
    /** Farthest leaf from a log that does not decay (vanilla: distance 7 decays). */
    static final int MAX_LEAF_DISTANCE = 6;

    /**
     * LOG/WOOD are wood (leaf distance counts from them), ROOT the palette's root block (mangrove roots: no wood for
     * leaves), HANGING what hangs under a leaf (propagule, pale moss), BEE_NEST a nest on the trunk side.
     */
    enum Kind { LOG, LEAVES, VINE, FLOWERING_LEAVES, WOOD, ROOT, HANGING, BEE_NEST, CAP, LIGHT, RISING }

    record Cell(Kind kind, Axis axis, BlockFace face, int distance) {
        static Cell log(Axis axis) { return new Cell(Kind.LOG, axis, null, 0); }

        static final Cell LEAF = new Cell(Kind.LEAVES, null, null, 7);
        static final Cell FLOWERING = new Cell(Kind.FLOWERING_LEAVES, null, null, 7);
        static final Cell WOOD = new Cell(Kind.WOOD, null, null, 0);
        static final Cell ROOT = new Cell(Kind.ROOT, null, null, 0);
        static final Cell HANG = new Cell(Kind.HANGING, null, null, 0);
        /** 1.52.0: a cap block of a huge mushroom or fungus, a shroomlight in it, a twisting vine standing on it. */
        static final Cell CAP = new Cell(Kind.CAP, null, null, 0);
        static final Cell LIGHT = new Cell(Kind.LIGHT, null, null, 0);
        static final Cell RISE = new Cell(Kind.RISING, null, null, 0);

        static Cell vine(BlockFace face) { return new Cell(Kind.VINE, null, face, 0); }

        boolean leaves() { return kind == Kind.LEAVES || kind == Kind.FLOWERING_LEAVES; }

        /** Leaves or cap blocks: what forms the crown (things hang below it). */
        boolean crown() { return leaves() || kind == Kind.CAP || kind == Kind.LIGHT; }

        /** Wood for the leaf distance and for the trunk: logs and bark blocks. */
        boolean wood() { return kind == Kind.LOG || kind == Kind.WOOD; }
    }

    final Map<StructurePos, Cell> cells = new LinkedHashMap<>();

    void log(int x, int y, int z, Axis axis) { cells.put(new StructurePos(x, y, z), Cell.log(axis)); }

    /** A cell of a structural kind (wood, root) that replaces leaves and vines but no wood. */
    void solid(int x, int y, int z, Cell cell) {
        StructurePos pos = new StructurePos(x, y, z);
        Cell old = cells.get(pos);
        if (old == null || !(old.wood() || old.kind() == Kind.ROOT)) cells.put(pos, cell);
    }

    /** An attachment (hanging block, bee nest) only into an empty cell. */
    void extra(int x, int y, int z, Cell cell) { cells.putIfAbsent(new StructurePos(x, y, z), cell); }

    int wood() {
        int n = 0;
        for (Cell cell : cells.values()) if (cell.wood()) n++;
        return n;
    }

    /** A leaf where no log is planned yet. */
    void leaf(int x, int y, int z) { leaf(x, y, z, false); }

    void leaf(int x, int y, int z, boolean flowering) {
        StructurePos pos = new StructurePos(x, y, z);
        Cell old = cells.get(pos);
        if (old == null || old.kind() == Kind.VINE) cells.put(pos, flowering ? Cell.FLOWERING : Cell.LEAF);
    }

    /** A cap block where nothing but a vine is planned yet. */
    void cap(int x, int y, int z) {
        StructurePos pos = new StructurePos(x, y, z);
        Cell old = cells.get(pos);
        if (old == null || old.kind() == Kind.VINE) cells.put(pos, Cell.CAP);
    }

    void vine(int x, int y, int z, BlockFace face) { cells.putIfAbsent(new StructurePos(x, y, z), Cell.vine(face)); }

    int count(Kind kind) {
        int n = 0;
        for (Cell cell : cells.values()) if (cell.kind() == kind) n++;
        return n;
    }

    int sidewaysLogs() {
        int n = 0;
        for (Cell cell : cells.values()) if (cell.kind() == Kind.LOG && cell.axis() != Axis.Y) n++;
        return n;
    }

    /**
     * Keeps only cells {@code placeable} accepts (a log that cannot be placed drops the whole plan: returns false), sets
     * every leaf's distance through leaves from the nearest own log and drops leaves farther than
     * {@link #MAX_LEAF_DISTANCE} and vines whose leaf or log is gone.
     */
    boolean finish(Predicate<StructurePos> placeable) {
        return finish(placeable, placeable);
    }

    /** As {@link #finish(Predicate)}, with an own test for the logs (a trunk may take cells a leaf may not). */
    boolean finish(Predicate<StructurePos> logPlaceable, Predicate<StructurePos> placeable) {
        return finish(logPlaceable, (pos, kind) -> placeable.test(pos));
    }

    /**
     * As {@link #finish(Predicate, Predicate)} with a test per kind for everything that is no wood (roots may go into
     * water, for example). Roots that cannot be placed are left out; a root arch cut short simply ends there.
     */
    boolean finish(Predicate<StructurePos> logPlaceable, java.util.function.BiPredicate<StructurePos, Kind> placeable) {
        for (Map.Entry<StructurePos, Cell> e : cells.entrySet())
            if (e.getValue().wood() && !logPlaceable.test(e.getKey())) return false;
        cells.entrySet().removeIf(e -> !e.getValue().wood() && !placeable.test(e.getKey(), e.getValue().kind()));
        Map<StructurePos, Integer> distance = new HashMap<>();
        ArrayDeque<StructurePos> pending = new ArrayDeque<>();
        for (Map.Entry<StructurePos, Cell> e : cells.entrySet()) {
            if (e.getValue().wood()) { distance.put(e.getKey(), 0); pending.add(e.getKey()); }
        }
        while (!pending.isEmpty()) {
            StructurePos p = pending.removeFirst();
            int d = distance.get(p) + 1;
            if (d > MAX_LEAF_DISTANCE) continue;
            for (BlockFace face : FACES) {
                StructurePos n = p.add(face.getModX(), face.getModY(), face.getModZ());
                Cell cell = cells.get(n);
                if (cell == null || !cell.leaves() || distance.containsKey(n)) continue;
                distance.put(n, d);
                pending.addLast(n);
            }
        }
        cells.replaceAll((pos, cell) -> cell.leaves() && distance.containsKey(pos)
                ? new Cell(cell.kind(), null, null, distance.get(pos)) : cell);
        cells.entrySet().removeIf(e -> e.getValue().leaves() && !distance.containsKey(e.getKey()));
        cells.entrySet().removeIf(e -> e.getValue().kind() == Kind.VINE && !carried(e.getKey(), e.getValue().face()));
        // roots must hang together with the wood: an arch cut by a cell that could not be placed loses its far part
        dropLooseRoots();
        // what hangs needs a leaf right above; a nest needs wood beside it
        // caps and shroomlights hang together with the stem (they do not decay, but must not float); what hangs needs a
        // crown block above (through a column of what hangs), what rises (twisting vines) one below
        dropLoose(Kind.CAP, Kind.LIGHT);
        cells.entrySet().removeIf(e -> e.getValue().kind() == Kind.HANGING && !held(e.getKey(), Kind.HANGING, 1));
        cells.entrySet().removeIf(e -> e.getValue().kind() == Kind.RISING && !held(e.getKey(), Kind.RISING, -1));
        cells.entrySet().removeIf(e -> e.getValue().kind() == Kind.BEE_NEST && !woodBeside(e.getKey()));
        return true;
    }

    private void dropLooseRoots() {
        java.util.Set<StructurePos> reached = new java.util.HashSet<>();
        ArrayDeque<StructurePos> queue = new ArrayDeque<>();
        for (Map.Entry<StructurePos, Cell> e : cells.entrySet()) if (e.getValue().wood()) { reached.add(e.getKey()); queue.add(e.getKey()); }
        while (!queue.isEmpty()) {
            StructurePos p = queue.poll();
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                StructurePos n = p.add(dx, dy, dz);
                Cell c = cells.get(n);
                if (c != null && c.kind() == Kind.ROOT && reached.add(n)) queue.add(n);
            }
        }
        cells.entrySet().removeIf(e -> e.getValue().kind() == Kind.ROOT && !reached.contains(e.getKey()));
    }

    private boolean held(StructurePos pos, Kind column, int step) {
        StructurePos p = pos.add(0, step, 0);
        for (int k = 0; k < 16; k++, p = p.add(0, step, 0)) {
            Cell c = cells.get(p);
            if (c == null) return false;
            if (c.crown()) return true;
            if (c.kind() != column) return false;
        }
        return false;
    }

    /** Cells of the given kinds that do not reach wood through cells of those kinds (26-neighbourhood) are dropped. */
    private void dropLoose(Kind... kinds) {
        java.util.Set<Kind> set = java.util.EnumSet.noneOf(Kind.class);
        java.util.Collections.addAll(set, kinds);
        java.util.Set<StructurePos> reached = new java.util.HashSet<>();
        ArrayDeque<StructurePos> queue = new ArrayDeque<>();
        for (Map.Entry<StructurePos, Cell> e : cells.entrySet()) if (e.getValue().wood()) { reached.add(e.getKey()); queue.add(e.getKey()); }
        while (!queue.isEmpty()) {
            StructurePos p = queue.poll();
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                StructurePos n = p.add(dx, dy, dz);
                Cell c = cells.get(n);
                if (c != null && set.contains(c.kind()) && reached.add(n)) queue.add(n);
            }
        }
        cells.entrySet().removeIf(e -> set.contains(e.getValue().kind()) && !reached.contains(e.getKey()));
    }

    private boolean woodBeside(StructurePos pos) {
        for (BlockFace f : SIDES) { Cell c = cells.get(pos.add(f.getModX(), 0, f.getModZ())); if (c != null && c.wood()) return true; }
        return false;
    }

    /** A vine on {@code face} of its cell needs a log or leaf there (it may also hang under another vine). */
    private boolean carried(StructurePos pos, BlockFace face) {
        Cell side = cells.get(pos.add(face.getModX(), face.getModY(), face.getModZ()));
        if (side != null && side.kind() != Kind.VINE) return true;
        Cell above = cells.get(pos.add(0, 1, 0));
        return above != null && above.kind() == Kind.VINE && above.face() == face && carried(pos.add(0, 1, 0), face);
    }

    static final BlockFace[] FACES = {BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};
    static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};
}
