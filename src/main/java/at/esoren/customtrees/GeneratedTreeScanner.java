package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructureAccess;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.Material;

/**
 * Pure search and removal logic of the new-chunk pass. Base search only reads
 * the chunk itself (it runs on a chunk snapshot off the main thread); removal
 * only touches positions the given {@link StructureAccess} contains.
 */
final class GeneratedTreeScanner {
    static final Set<Material> SOILS = PaperCompat.materials(
            Material.GRASS_BLOCK, Material.DIRT, Material.COARSE_DIRT, Material.ROOTED_DIRT,
            Material.PODZOL, Material.MYCELIUM, Material.MOSS_BLOCK, PaperCompat.material("PALE_MOSS_BLOCK"),
            Material.MUD, Material.MUDDY_MANGROVE_ROOTS, Material.MANGROVE_ROOTS,
            Material.SAND, Material.RED_SAND);
    /** Upper bound of log blocks visited while measuring one generated tree. */
    static final int MAX_TRUNK_NODES = 8192;
    /** Largest horizontal distance from the base that belongs to one generated tree. */
    static final int MAX_REMOVAL_RADIUS = 18;
    static final int MIN_REMOVAL_RADIUS = 6;
    /** Extra horizontal margin around the measured logs for the crown. */
    static final int CROWN_MARGIN = 5;
    /** Highest log above the base that still counts as the same tree. */
    static final int MAX_TREE_HEIGHT = 112;
    /** Leaves above the highest log that are still removed with the tree. */
    static final int CROWN_CLEARANCE = 12;

    private GeneratedTreeScanner() {
    }

    /** Read-only view on one chunk, in world coordinates. */
    interface ChunkReader {
        Material type(int x, int y, int z);

        /** Highest non-air block of the column. */
        int highestY(int x, int z);
    }

    /** Positions the pass must never change. */
    @FunctionalInterface
    interface PositionFilter {
        boolean test(int x, int y, int z);
    }

    /**
     * A found tree. {@code kind} is the key of its forms in {@code forms.yml}: the species name for the nine log
     * species, or a wild kind of {@link WildKind} (azalea, huge mushrooms, Nether fungi; {@code species} null for those
     * without a log species).
     */
    record TreeBase(StructurePos position, TreeSpecies species, String kind) {
        TreeBase(StructurePos position, TreeSpecies species) {
            this(position, species, species.name().toLowerCase(java.util.Locale.ROOT));
        }

        WildKind wild() { return WildKind.of(kind); }
    }

    /**
     * Second 1.52.0 run: generated "trees" that are no log species of Core, replaced from {@code forms.yml} as well. Each
     * names its stem blocks, its crown blocks (null: leaves, as for azalea), the soil it stands on, and whether its crown
     * blocks touch the stem only at corners (mushroom caps: the walls meet the top diagonally).
     */
    enum WildKind {
        AZALEA("azalea", PaperCompat.materials(Material.OAK_LOG), null, PaperCompat.materials(Material.ROOTED_DIRT)),
        RED_MUSHROOM("red_mushroom", PaperCompat.materials(Material.MUSHROOM_STEM), PaperCompat.materials(Material.RED_MUSHROOM_BLOCK), MUSHROOM_SOIL()),
        BROWN_MUSHROOM("brown_mushroom", PaperCompat.materials(Material.MUSHROOM_STEM), PaperCompat.materials(Material.BROWN_MUSHROOM_BLOCK), MUSHROOM_SOIL()),
        CRIMSON_FUNGUS("crimson_fungus", PaperCompat.materials(Material.CRIMSON_STEM, Material.CRIMSON_HYPHAE),
                PaperCompat.materials(Material.NETHER_WART_BLOCK, Material.SHROOMLIGHT), PaperCompat.materials(Material.CRIMSON_NYLIUM)),
        WARPED_FUNGUS("warped_fungus", PaperCompat.materials(Material.WARPED_STEM, Material.WARPED_HYPHAE),
                PaperCompat.materials(Material.WARPED_WART_BLOCK, Material.SHROOMLIGHT), PaperCompat.materials(Material.WARPED_NYLIUM));

        final String key;
        final Set<Material> stems, caps, soils;

        WildKind(String key, Set<Material> stems, Set<Material> caps, Set<Material> soils) {
            this.key = key; this.stems = stems; this.caps = caps; this.soils = soils;
        }

        private static Set<Material> MUSHROOM_SOIL() {
            return PaperCompat.materials(Material.MYCELIUM, Material.GRASS_BLOCK, Material.DIRT, Material.COARSE_DIRT, Material.PODZOL,
                    Material.ROOTED_DIRT, Material.MOSS_BLOCK);
        }

        static WildKind of(String key) {
            for (WildKind k : values()) if (k.key.equals(key)) return k;
            return null;
        }

        boolean stem(Material m) { return m != null && stems.contains(m); }

        /** Crown blocks: the caps, or any leaves for a kind with leaves. */
        boolean crown(Material m) { return m != null && (caps == null ? m.name().endsWith("_LEAVES") : caps.contains(m)); }

        boolean nether() { return this == CRIMSON_FUNGUS || this == WARPED_FUNGUS; }
    }

    /**
     * The huge mushroom or fungus whose stem stands at {@code x y z} on {@code below}, or null. A mushroom's kind comes
     * from its cap blocks near the stem's top (read in this chunk only).
     */
    static WildKind capKind(ChunkReader reader, int x, int y, int z, Material stem, Material below, int startX, int startZ, int maxHeight) {
        if (stem == Material.CRIMSON_STEM) return below == Material.CRIMSON_NYLIUM ? WildKind.CRIMSON_FUNGUS : null;
        if (stem == Material.WARPED_STEM) return below == Material.WARPED_NYLIUM ? WildKind.WARPED_FUNGUS : null;
        if (stem != Material.MUSHROOM_STEM || !WildKind.RED_MUSHROOM.soils.contains(below)) return null;
        int top = y;
        while (top + 1 < maxHeight && reader.type(x, top + 1, z) == Material.MUSHROOM_STEM) top++;
        int red = 0, brown = 0;
        for (int dy = -3; dy <= 1; dy++) for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            int nx = x + dx, nz = z + dz;
            if (nx < startX || nx >= startX + 16 || nz < startZ || nz >= startZ + 16 || top + dy >= maxHeight) continue;
            Material m = reader.type(nx, top + dy, nz);
            if (m == Material.RED_MUSHROOM_BLOCK) red++;
            else if (m == Material.BROWN_MUSHROOM_BLOCK) brown++;
        }
        if (red == 0 && brown == 0) return null;
        return red >= brown ? WildKind.RED_MUSHROOM : WildKind.BROWN_MUSHROOM;
    }

    /**
     * What one replacement removes: {@code logs} are the logs (and creaking hearts) connected to the base; empty = the
     * whole box of {@code radius} around the base (the removal before 1.51.0, kept for callers without a measurement).
     */
    record TreeRemoval(TreeBase base, int topY, int radius, Set<StructurePos> logs) {
        TreeRemoval(TreeBase base, int topY, int radius) {
            this(base, topY, radius, Set.of());
        }
    }

    static List<TreeBase> findBases(ChunkReader reader, long seed, int startX, int startZ,
            int minHeight, int maxHeight, int scanDepth, double replacementChance) {
        return findBases(reader, seed, startX, startZ, minHeight, maxHeight, scanDepth, replacementChance, false);
    }

    /**
     * As above; {@code nether}: the whole column is searched (the roof is the highest block) and every floor of it, and
     * only Nether fungi are taken.
     */
    static List<TreeBase> findBases(ChunkReader reader, long seed, int startX, int startZ,
            int minHeight, int maxHeight, int scanDepth, double replacementChance, boolean nether) {
        List<TreeBase> bases = new ArrayList<>();
        for (int x = startX; x < startX + 16; x++) {
            for (int z = startZ; z < startZ + 16; z++) {
                int top = Math.min(maxHeight - 1, nether ? maxHeight - 1 : reader.highestY(x, z));
                int bottom = nether ? minHeight + 1 : Math.max(minHeight + 1, top - scanDepth);
                for (int y = top; y >= bottom; y--) {
                    Material type = reader.type(x, y, z);
                    Material below = reader.type(x, y - 1, z);
                    TreeSpecies species = nether ? null : TreeSpecies.fromLog(type);
                    TreeBase candidate = null;
                    if (species != null && SOILS.contains(below)) {
                        // A jungle bush (one log under leaves) or the stump of a fallen tree is no tree: replaced by a
                        // full custom tree it doubled the trees of a jungle (owner report 2026-11-28).
                        if (bush(reader, x, y, z, startX, startZ, minHeight, maxHeight)) break;
                        // An azalea tree (oak logs on rooted dirt over a lush cave): a wild kind of its own since the
                        // second 1.52.0 run (its azalea leaves are no oak leaves; the rooted dirt below stays).
                        if (below == Material.ROOTED_DIRT) {
                            if (species != TreeSpecies.OAK) break;
                            candidate = new TreeBase(new StructurePos(x, y, z), species, WildKind.AZALEA.key);
                        } else candidate = new TreeBase(new StructurePos(x, y, z), species);
                    } else {
                        WildKind cap = capKind(reader, x, y, z, type, below, startX, startZ, maxHeight);
                        if (cap != null && cap.nether() == nether) {
                            if (count(reader, x, y, z, startX, startZ, minHeight, maxHeight, cap::stem) < MIN_TREE_LOGS) { if (!nether) break; else continue; }
                            candidate = new TreeBase(new StructurePos(x, y, z), null, cap.key);
                        }
                    }
                    if (candidate == null) continue;
                    if (!isSameTrunkAlreadyFound(bases, candidate)
                            && replacementRoll(seed, x, y, z) < replacementChance) {
                        bases.add(candidate);
                    }
                    if (!nether) break;
                    y--; // the soil below; the next floor of the Nether column follows
                }
            }
        }
        return bases;
    }

    /** Connected (26-neighbourhood) blocks of {@code stem} from x y z inside the chunk, counted up to {@link #MIN_TREE_LOGS}. */
    static int count(ChunkReader reader, int x, int y, int z, int startX, int startZ, int minHeight, int maxHeight,
            java.util.function.Predicate<Material> stem) {
        ArrayDeque<long[]> pending = new ArrayDeque<>();
        Set<Long> seen = new HashSet<>();
        pending.add(new long[] {x, y, z});
        seen.add(FreshChunks.pack(x, y, z));
        int n = 1;
        while (!pending.isEmpty() && n < MIN_TREE_LOGS) {
            long[] p = pending.removeFirst();
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                int nx = (int) p[0] + dx, ny = (int) p[1] + dy, nz = (int) p[2] + dz;
                if (nx < startX || nx >= startX + 16 || nz < startZ || nz >= startZ + 16 || ny <= minHeight || ny >= maxHeight) continue;
                if (!stem.test(reader.type(nx, ny, nz)) || !seen.add(FreshChunks.pack(nx, ny, nz))) continue;
                n++;
                pending.add(new long[] {nx, ny, nz});
            }
        }
        return n;
    }

    /** Logs a generated tree has at least; fewer connected logs (bushes, stumps) are left alone. */
    static final int MIN_TREE_LOGS = 3;

    /**
     * Whether the log at the base belongs to fewer than {@link #MIN_TREE_LOGS} connected logs (26-neighbourhood) inside
     * the chunk: a vanilla jungle bush or the stump of a fallen tree. A trunk crossing the chunk border still has its
     * own column inside, so real trees always reach the count.
     */
    static boolean bush(ChunkReader reader, int x, int y, int z, int startX, int startZ, int minHeight, int maxHeight) {
        ArrayDeque<long[]> pending = new ArrayDeque<>();
        Set<Long> seen = new HashSet<>();
        pending.add(new long[] {x, y, z});
        seen.add(FreshChunks.pack(x, y, z));
        int logs = 1;
        while (!pending.isEmpty()) {
            long[] p = pending.removeFirst();
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                int nx = (int) p[0] + dx, ny = (int) p[1] + dy, nz = (int) p[2] + dz;
                if (nx < startX || nx >= startX + 16 || nz < startZ || nz >= startZ + 16 || ny <= minHeight || ny >= maxHeight) continue;
                if (!TreeSpecies.isLog(reader.type(nx, ny, nz)) || !seen.add(FreshChunks.pack(nx, ny, nz))) continue;
                if (++logs >= MIN_TREE_LOGS) return false;
                pending.add(new long[] {nx, ny, nz});
            }
        }
        return true;
    }

    static double replacementRoll(long seed, int x, int y, int z) {
        long mixed = seed;
        mixed ^= (long) x * 0x9E3779B97F4A7C15L;
        mixed ^= (long) z * 0xC2B2AE3D27D4EB4FL;
        mixed ^= (long) y * 0x165667B19E3779F9L;
        mixed ^= mixed >>> 30;
        mixed *= 0xBF58476D1CE4E5B9L;
        mixed ^= mixed >>> 27;
        mixed *= 0x94D049BB133111EBL;
        mixed ^= mixed >>> 31;
        return (mixed >>> 11) * 0x1.0p-53;
    }

    private static boolean isSameTrunkAlreadyFound(List<TreeBase> bases, TreeBase candidate) {
        for (TreeBase existing : bases) {
            if (existing.kind().equals(candidate.kind())
                    && Math.abs(existing.position().x() - candidate.position().x()) <= 2
                    && Math.abs(existing.position().z() - candidate.position().z()) <= 2
                    && Math.abs(existing.position().y() - candidate.position().y()) <= 1) {
                return true;
            }
        }
        return false;
    }

    /**
     * What belongs to a tree of a kind: its wood (also the wood of neighbours, to share the crown fairly), its crown
     * blocks, how far (through crown blocks) the crown reaches from the wood, and whether crown blocks connect at corners
     * too (mushroom caps: the walls meet the top only diagonally).
     */
    record Rule(java.util.function.Predicate<Material> wood, java.util.function.Predicate<Material> crown, int reach, boolean corners) {
        static final Rule TREE = new Rule(m -> TreeSpecies.isLog(m) || (m != null && m == PaperCompat.CREAKING_HEART),
                GeneratedTreeScanner::leaves, LEAF_REACH, false);

        static Rule of(TreeBase base) {
            WildKind wild = base.wild();
            if (wild == null || wild.caps == null) return TREE;
            return new Rule(wild::stem, wild::crown, 10, true);
        }
    }

    static TreeRemoval measure(StructureAccess access, TreeBase base, PositionFilter keep) {
        Rule rule = Rule.of(base);
        ArrayDeque<StructurePos> pending = new ArrayDeque<>();
        Set<StructurePos> visited = new HashSet<>();
        StructurePos origin = base.position();
        pending.add(origin);
        int top = origin.y();
        int horizontalReach = 0;
        Set<StructurePos> logs = new HashSet<>();
        while (!pending.isEmpty() && visited.size() < MAX_TRUNK_NODES) {
            StructurePos position = pending.removeFirst();
            Material type;
            if (!visited.add(position)
                    || Math.abs(position.x() - origin.x()) > MAX_REMOVAL_RADIUS
                    || Math.abs(position.z() - origin.z()) > MAX_REMOVAL_RADIUS
                    || position.y() < origin.y() - 3
                    || position.y() > origin.y() + MAX_TREE_HEIGHT
                    || !access.contains(position.x(), position.y(), position.z())
                    || keep.test(position.x(), position.y(), position.z())
                    || !rule.wood().test(access.getType(position.x(), position.y(), position.z()))) {
                continue;
            }
            logs.add(position);
            top = Math.max(top, position.y());
            horizontalReach = Math.max(horizontalReach,
                    Math.max(Math.abs(position.x() - origin.x()), Math.abs(position.z() - origin.z())));
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx != 0 || dy != 0 || dz != 0) {
                            pending.add(position.add(dx, dy, dz));
                        }
                    }
                }
            }
        }
        int heightRadius = (top - origin.y()) / 3 + 4;
        int radius = Math.max(MIN_REMOVAL_RADIUS, Math.min(MAX_REMOVAL_RADIUS,
                Math.max(horizontalReach + CROWN_MARGIN, heightRadius)));
        return new TreeRemoval(base, top, radius, logs);
    }

    /** Leaves at most this many steps (through leaves) from their own wood belong to a tree (vanilla decay distance). */
    static final int LEAF_REACH = 6;
    /** Extra reach around the removal box in which logs of neighbouring trees are looked for. */
    static final int NEIGHBOUR_MARGIN = LEAF_REACH + 1;

    /**
     * 1.51.0: removes only the measured tree. Its logs, the leaves strictly closer (through leaves) to its wood than to
     * any other tree's wood, the vines, cocoa, hanging moss and propagules hanging on what goes, and the snow lying on
     * it. Before, every log and leaf in a box of up to 18 blocks around the base went, so in a dense forest one
     * replacement cut down its neighbours (a taiga test area kept 108 of 212 trees with 1.50.0).
     */
    private static Removed removeOwn(StructureAccess access, TreeRemoval removal, PositionFilter keep, PositionFilter wet) {
        StructurePos base = removal.base().position();
        int r = removal.radius(), minY = base.y() - 3, maxY = removal.topY() + CROWN_CLEARANCE;
        Set<StructurePos> own = removal.logs();
        Rule rule = Rule.of(removal.base());
        java.util.Map<StructurePos, Integer> ownDepth = new java.util.HashMap<>(), foreignDepth = new java.util.HashMap<>();
        ArrayDeque<StructurePos> ownQueue = new ArrayDeque<>(), foreignQueue = new ArrayDeque<>();
        for (StructurePos p : own) { ownDepth.put(p, 0); ownQueue.add(p); }
        int reach = r + Math.max(NEIGHBOUR_MARGIN, rule.reach() + 1);
        for (int x = base.x() - reach; x <= base.x() + reach; x++) for (int z = base.z() - reach; z <= base.z() + reach; z++)
            for (int y = minY; y <= maxY; y++) {
                if (!access.contains(x, y, z)) continue;
                StructurePos p = new StructurePos(x, y, z);
                if (own.contains(p)) continue;
                if (rule.wood().test(access.getType(x, y, z))) {
                    foreignDepth.put(p, 0);
                    foreignQueue.add(p);
                }
            }
        leafDistances(access, ownQueue, ownDepth, base, reach, minY, maxY, rule);
        leafDistances(access, foreignQueue, foreignDepth, base, reach, minY, maxY, rule);
        Set<StructurePos> gone = new HashSet<>();
        int removed = 0, hearts = 0, snow = 0;
        for (StructurePos p : own) {
            if (keep.test(p.x(), p.y(), p.z())) continue;
            if (access.getType(p.x(), p.y(), p.z()) == PaperCompat.CREAKING_HEART) hearts++;
            access.setType(p.x(), p.y(), p.z(), Material.AIR);
            gone.add(p);
            removed++;
        }
        for (java.util.Map.Entry<StructurePos, Integer> e : ownDepth.entrySet()) {
            StructurePos p = e.getKey();
            int d = e.getValue();
            if (d == 0) continue;
            Integer other = foreignDepth.get(p);
            if (other != null && other <= d) continue;
            // A leaf an earlier pass built always stays: its wood is a tree the pass built, which no removal takes. (Before the
            // second 1.52.0 run it stayed only while visible wood held it; when that tree stood in a chunk no longer fresh,
            // its wood was invisible and 12 leaves of a new oak went, leaving the rest of its crown without wood.)
            if (keep.test(p.x(), p.y(), p.z())) continue;
            access.setType(p.x(), p.y(), p.z(), Material.AIR);
            gone.add(p);
            removed++;
        }
        // Second 1.52.0 run: a leaf that stayed because a neighbour's wood was as close as this tree's may have reached that
        // wood only through leaves that just went; then it hangs alone and would decay (10 birch leaves in a line in the
        // lush-cave test area, 1.51.0 left the same). Leaves of this tree that no remaining wood reaches go as well.
        java.util.Map<StructurePos, Integer> after = new java.util.HashMap<>();
        ArrayDeque<StructurePos> afterQueue = new ArrayDeque<>();
        for (java.util.Map.Entry<StructurePos, Integer> e : foreignDepth.entrySet()) if (e.getValue() == 0) { after.put(e.getKey(), 0); afterQueue.add(e.getKey()); }
        // Wood the pass cannot see (a chunk no longer fresh, a protected region, outside the box) may hold a leaf: a leaf
        // next to such a cell counts as held, so nothing that might be carried is taken.
        for (StructurePos p : ownDepth.keySet()) {
            if (after.containsKey(p) || gone.contains(p)) continue;
            for (int[] f : FACES) {
                StructurePos n = p.add(f[0], f[1], f[2]);
                if (!access.contains(n.x(), n.y(), n.z()) || Math.abs(n.x() - base.x()) > reach || Math.abs(n.z() - base.z()) > reach
                        || n.y() < minY || n.y() > maxY) { after.put(p, 0); afterQueue.add(p); break; }
            }
        }
        leafDistances(access, afterQueue, after, base, reach, minY, maxY, rule);
        for (java.util.Map.Entry<StructurePos, Integer> e : ownDepth.entrySet()) {
            StructurePos p = e.getKey();
            // what an earlier job built is never taken here (its wood may lie where this pass cannot look)
            if (e.getValue() == 0 || gone.contains(p) || after.containsKey(p) || keep.test(p.x(), p.y(), p.z())) continue;
            if (!rule.crown().test(access.getType(p.x(), p.y(), p.z()))) continue;
            access.setType(p.x(), p.y(), p.z(), Material.AIR);
            gone.add(p);
            removed++;
        }
        // 1.52.0: a mangrove's own roots go too (its arches would stay in the swamp), water stays where they were wet
        if (removal.base().species() == TreeSpecies.MANGROVE && !own.isEmpty()) {
            for (StructurePos p : ownRoots(access, removal, keep)) {
                access.setType(p.x(), p.y(), p.z(), wet.test(p.x(), p.y(), p.z()) ? Material.WATER : Material.AIR);
                gone.add(p);
                removed++;
            }
            for (StructurePos p : List.copyOf(gone)) {
                int y = p.y() + 1;
                if (!gone.contains(new StructurePos(p.x(), y, p.z())) && access.contains(p.x(), y, p.z())
                        && TimberBlocks.carpet(access.getType(p.x(), y, p.z())) && !keep.test(p.x(), y, p.z())) {
                    access.setType(p.x(), y, p.z(), Material.AIR);
                    gone.add(new StructurePos(p.x(), y, p.z()));
                    removed++;
                }
            }
        }
        // attachments next to what went; a hanging vine or moss takes the ones below it along
        for (StructurePos p : List.copyOf(gone)) {
            for (int[] f : FACES) {
                StructurePos n = p.add(f[0], f[1], f[2]);
                while (!gone.contains(n) && access.contains(n.x(), n.y(), n.z()) && !keep.test(n.x(), n.y(), n.z())
                        && attachment(access.getType(n.x(), n.y(), n.z()))) {
                    // twisting vines stand on what went and go upwards; everything else hangs and goes downwards
                    int step = rising(access.getType(n.x(), n.y(), n.z())) ? 1 : -1;
                    access.setType(n.x(), n.y(), n.z(), Material.AIR);
                    gone.add(n);
                    removed++;
                    n = n.add(0, step, 0);
                }
            }
        }
        // snow that lay on what went (stacked layers too)
        for (StructurePos p : List.copyOf(gone)) {
            for (int y = p.y() + 1; y <= maxY + 2; y++) {
                if (gone.contains(new StructurePos(p.x(), y, p.z())) || !access.contains(p.x(), y, p.z())) break;
                if (access.getType(p.x(), y, p.z()) != Material.SNOW || keep.test(p.x(), y, p.z())) break;
                access.setType(p.x(), y, p.z(), Material.AIR);
                gone.add(new StructurePos(p.x(), y, p.z()));
                snow++;
            }
        }
        return new Removed(removed, hearts, snow);
    }

    /** The measured mangrove's own roots, by the same rule as timber ({@link TimberScanner#rootsOf}). */
    static List<StructurePos> ownRoots(StructureAccess access, TreeRemoval removal, PositionFilter keep) {
        StructurePos base = removal.base().position();
        TimberScanner.View view = (x, y, z) -> {
            if (!access.contains(x, y, z)) return null;
            Material type = access.getType(x, y, z);
            if (keep.test(x, y, z)) return TimberScanner.Cell.of(Material.BARRIER);
            return TimberScanner.Cell.of(type);
        };
        Set<Long> logs = new HashSet<>();
        int minY = Integer.MAX_VALUE;
        for (StructurePos p : removal.logs()) minY = Math.min(minY, p.y());
        List<Long> slice = new ArrayList<>();
        for (StructurePos p : removal.logs()) {
            long packed = TimberScanner.pack(p.x(), p.y(), p.z());
            logs.add(packed);
            if (p.y() == minY) slice.add(packed);
        }
        TimberScanner.Limits limits = new TimberScanner.Limits(MAX_TRUNK_NODES, MAX_REMOVAL_RADIUS, MAX_TREE_HEIGHT, 0, false);
        List<StructurePos> out = new ArrayList<>();
        for (long r : TimberScanner.rootsOf(view, "MANGROVE", logs, slice, minY, base.x(), base.z(), limits))
            out.add(new StructurePos(TimberScanner.x(r), TimberScanner.y(r), TimberScanner.z(r)));
        return out;
    }

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /** Any leaves, also azalea leaves (they hang in vanilla oaks of lush caves) and leaves of newer species. */
    static boolean leaves(Material type) {
        return type != null && (TreeSpecies.isLeaves(type) || type.name().endsWith("_LEAVES"));
    }

    private static boolean attachment(Material type) {
        return type == Material.VINE || type == Material.COCOA || (type != null && type == PaperCompat.PALE_HANGING_MOSS)
                || type == Material.MANGROVE_PROPAGULE || (type != null && type.name().equals("SHELF_MUSHROOM"))
                || type == Material.WEEPING_VINES || type == Material.WEEPING_VINES_PLANT || rising(type);
    }

    private static boolean rising(Material type) { return type == Material.TWISTING_VINES || type == Material.TWISTING_VINES_PLANT; }

    private static final int[][] AROUND;
    static {
        List<int[]> around = new ArrayList<>();
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++)
            if (dx != 0 || dy != 0 || dz != 0) around.add(new int[] {dx, dy, dz});
        AROUND = around.toArray(new int[0][]);
    }

    private static void leafDistances(StructureAccess access, ArrayDeque<StructurePos> queue, java.util.Map<StructurePos, Integer> depth,
            StructurePos base, int reach, int minY, int maxY, Rule rule) {
        while (!queue.isEmpty()) {
            StructurePos p = queue.removeFirst();
            int d = depth.get(p) + 1;
            if (d > rule.reach()) continue;
            for (int[] f : rule.corners() ? AROUND : FACES) {
                StructurePos n = p.add(f[0], f[1], f[2]);
                if (depth.containsKey(n) || Math.abs(n.x() - base.x()) > reach || Math.abs(n.z() - base.z()) > reach
                        || n.y() < minY || n.y() > maxY || !access.contains(n.x(), n.y(), n.z())
                        || !rule.crown().test(access.getType(n.x(), n.y(), n.z()))) continue;
                depth.put(n, d);
                queue.addLast(n);
            }
        }
    }

    /**
     * Cleared blocks of one removal; {@code hearts} = creaking hearts among them (vanilla pale oaks carry some);
     * {@code snow} = snow layers that lay on the removed tree (cold biomes) and were cleared with it.
     */
    record Removed(int blocks, int hearts, int snow) {
        Removed(int blocks, int hearts) { this(blocks, hearts, 0); }
    }

    /** Clears logs, leaves, vines and cocoa of the measured tree; returns the number of cleared blocks. */
    static int remove(StructureAccess access, TreeRemoval removal, PositionFilter keep) {
        return removeCounting(access, removal, keep).blocks();
    }

    /**
     * Like {@link #remove}, and also clears creaking hearts: they sit inside vanilla pale oak trunks and stayed behind in
     * the air when the trunk around them was replaced. The count lets the replacement keep them.
     */
    static Removed removeCounting(StructureAccess access, TreeRemoval removal, PositionFilter keep) {
        return removeCounting(access, removal, keep, (x, y, z) -> false);
    }

    /** As {@link #removeCounting(StructureAccess, TreeRemoval, PositionFilter)}; {@code wet} = the block there is waterlogged. */
    static Removed removeCounting(StructureAccess access, TreeRemoval removal, PositionFilter keep, PositionFilter wet) {
        if (!removal.logs().isEmpty()) return removeOwn(access, removal, keep, wet);
        StructurePos base = removal.base().position();
        int removed = 0, hearts = 0, snow = 0;
        for (int x = base.x() - removal.radius(); x <= base.x() + removal.radius(); x++) {
            for (int z = base.z() - removal.radius(); z <= base.z() + removal.radius(); z++) {
                // Snow the world generator laid on the tree (cold biomes) goes with the tree: left behind it floated in
                // rings where the old crown was, and blocked the new trunk (owner report 2026-11-28). y runs upwards, so
                // "the block below was cleared" is known when the snow is reached; stacked layers follow.
                boolean belowCleared = false;
                for (int y = base.y(); y <= removal.topY() + CROWN_CLEARANCE + 1; y++) {
                    if (!access.contains(x, y, z)) {
                        belowCleared = false;
                        continue;
                    }
                    Material material = access.getType(x, y, z);
                    boolean heart = material != null && material == PaperCompat.CREAKING_HEART;
                    if (material == Material.SNOW) {
                        if (belowCleared && !keep.test(x, y, z)) {
                            access.setType(x, y, z, Material.AIR);
                            snow++;
                        } else belowCleared = false;
                        continue;
                    }
                    if (y <= removal.topY() + CROWN_CLEARANCE
                            && (TreeSpecies.isLog(material) || TreeSpecies.isLeaves(material)
                            || material == Material.VINE || material == Material.COCOA || heart
                            || material == PaperCompat.PALE_HANGING_MOSS || material == Material.MANGROVE_PROPAGULE)
                            && !keep.test(x, y, z)) {
                        access.setType(x, y, z, Material.AIR);
                        removed++;
                        if (heart) hearts++;
                        belowCleared = true;
                    } else belowCleared = false;
                }
            }
        }
        return new Removed(removed, hearts, snow);
    }
}
