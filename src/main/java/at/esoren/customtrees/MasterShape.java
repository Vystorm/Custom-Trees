package at.esoren.customtrees;

import at.esoren.customtrees.MasterRecipe.Expr;
import at.esoren.customtrees.MasterRecipe.Piece;
import at.esoren.customtrees.MasterRecipe.Value;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Builds one master tree from its recipe: runs the named shape pieces of {@code masters.yml} in order on a
 * {@link MasterGrid}, then the underground roots, removes loose wood fragments and measures crown and roots. Every
 * piece is a parameterised building block (a stem, uneven roots, limbs with their own crown domes, the strangler
 * lattice, a spiral of shelf caps ...); no species has its own code. Pure and deterministic for a seed.
 */
final class MasterShape extends MasterGrid {
    /** Pieces that make trunk and roots; the root reach is measured before the first other piece. */
    private static final Set<String> FOOT_PIECES = Set.of("stem", "burls", "roots", "legs", "lattice", "torch-stems", "mound");

    final MasterRecipe recipe;
    /** Rune facing (radians, x = cos, z = sin) and the tree's own rotation. */
    final double facing, ph;
    /** Shortening of the roots and widening of the crown for the crown rule (1 = as in the recipe). */
    final double rootFactor;
    private final List<double[]> domes = new ArrayList<>();
    private double[] lead;
    private int salt = 1;
    private boolean rootsMeasured;
    double rootReach, crownRadius;
    int runeBottom;
    // torch stems (stems drawn by torch-stems, used by torch-crown)
    private double[][] torchX, torchZ;
    private int[] torchTop;

    MasterShape(MasterRecipe recipe, long seed, int height, int radius, double scale, double facing, double rootFactor, int extent, int depth) {
        super(seed, height, radius, scale, extent, depth);
        this.recipe = recipe; this.facing = facing; this.rootFactor = rootFactor;
        double base = recipe.orientFacing() ? facing + Math.toRadians(recipe.orientOffset()) : random.nextDouble() * TAU;
        this.ph = base + (random.nextDouble() - .5) * Math.toRadians(recipe.orientJitter());
    }

    /** Grid extent (half width) that holds a crown of this radius with drapes, roots and fallen limbs. */
    static int extentFor(int radius) { return Math.max(80, (int) Math.ceil(radius * 1.32) + 30); }

    MasterShape build() {
        for (Piece p : recipe.pieces()) {
            if (!rootsMeasured && !FOOT_PIECES.contains(p.type())) measureRoots();
            run(p);
            salt++;
        }
        if (!rootsMeasured) measureRoots();
        runeBottom = (int) Math.round(recipe.runeBottom().eval(height, radius));
        underground();
        removeLooseWood();
        measureCrown();
        return this;
    }

    // ------------------------------------------------------------------ values
    private double v(Piece p, String k, double def) {
        Object o = p.get(k);
        if (!(o instanceof Value val)) return def;
        double lo = val.lo().eval(height, radius);
        if (!val.range()) return lo;
        return lo + (val.hi().eval(height, radius) - lo) * random.nextDouble();
    }
    private double v(Piece p, String k) { return v(p, k, 0); }
    /** [min, max] of a value without rolling it (a single number gives min = max). */
    private double[] span(Piece p, String k, double lo, double hi) {
        Object o = p.get(k);
        if (!(o instanceof Value val)) return new double[]{lo, hi};
        double a = val.lo().eval(height, radius);
        return new double[]{a, val.range() ? val.hi().eval(height, radius) : a};
    }
    private static int n(Piece p, String k, int def) { return p.get(k) instanceof Integer i ? i : def; }
    private static boolean b(Piece p, String k, boolean def) { return p.get(k) instanceof Boolean x ? x : def; }
    private static String w(Piece p, String k, String def) { return p.get(k) instanceof String s ? s : def; }
    @SuppressWarnings("unchecked")
    private List<Double> nums(Piece p, String k) {
        List<Double> out = new ArrayList<>();
        if (p.get(k) instanceof List<?> l) for (Object e : l) out.add(((Expr) e).eval(height, radius));
        return out;
    }
    @SuppressWarnings("unchecked")
    private static List<Piece> entries(Piece p) { return p.get("list") instanceof List<?> l ? (List<Piece>) l : List.of(); }
    private static double rad(double degrees) { return Math.toRadians(degrees); }
    private double lean(double amount) { return (random.nextDouble() * 2 - 1) * amount * hs; }
    private int spineY(double y) { return Math.max(Math.max(0, spineBottom), Math.min(spineTop, (int) Math.round(y))); }
    private byte block(String name) {
        return switch (name) {
            case "vine" -> VINE; case "hanging" -> HANG; case "glow-berries" -> GLOWV; case "hanging-roots" -> HROOT;
            case "propagule" -> PROPAGULE; case "petals" -> PETAL; case "carpet" -> CARPET; default -> LEAF;
        };
    }

    private void run(Piece p) {
        switch (p.type()) {
            case "stem" -> stemPiece(p);
            case "burls" -> burls(n(p, "count", 10));
            case "roots" -> {
                double[] reach = span(p, "reach", 10, 30), start = span(p, "start", 4, 12);
                double k = scale * rootFactor;
                rootsUneven(n(p, "count", 10), Math.max(4, reach[0] * k), Math.max(5, reach[1] * k), start[0], start[1], v(p, "r0", 4),
                        switch (w(p, "style", "surface")) { case "fin" -> FIN; case "arch" -> ARCH; default -> SURFACE; },
                        ph + rad(v(p, "gap-angle", 0)), rad(v(p, "gap", 0)));
            }
            case "limbs" -> limbs(p);
            case "sag-limbs" -> sagLimbs(p);
            case "dome" -> {
                double x = v(p, "x", 0), z = v(p, "z", 0);
                if (p.has("angle")) { double a = ph + rad(v(p, "angle")), d = v(p, "distance"); x = Math.cos(a) * d; z = Math.sin(a) * d; }
                domes.add(new double[]{x, v(p, "y"), z, v(p, "rx"), v(p, "ry")});
            }
            case "crown" -> {
                colonize(domeEnvelope(v(p, "lump", .45), v(p, "shell", .25), 80 + salt), v(p, "from", height * .3), v(p, "to", height - 3),
                        v(p, "reach", radius * 1.15), n(p, "points", 2000), v(p, "tropism", 0), v(p, "wobble", .3));
                finishSkeleton(v(p, "limb-r", 4), v(p, "leaf", 4.6 * Math.sqrt(rs)), v(p, "flat", .6), v(p, "holes", .1), b(p, "draw-seeds", true));
                domes.clear();
            }
            case "clear-zone" -> {
                double below = v(p, "below"), r = v(p, "radius");
                for (int y = 0; y < Math.min(height, below); y++) for (int x = -extent; x < extent; x++) for (int z = -extent; z < extent; z++)
                    if (Math.hypot(x, z) < r && leafy(grid[index(x, y, z)])) grid[index(x, y, z)] = EMPTY;
            }
            case "gaps" -> {
                double[] from = span(p, "from", height * .4, height * .4), to = span(p, "to", height * .7, height * .7);
                for (int k = 0, c = n(p, "count", 3); k < c; k++) {
                    double a = random.nextDouble() * TAU, d = v(p, "spread", radius * .6) * (.25 + .6 * random.nextDouble());
                    double y = from[0] + (to[0] - from[0]) * random.nextDouble(), r = v(p, "size", 6);
                    clearLeaves(Math.cos(a) * d, y, Math.sin(a) * d, Math.cos(a) * d, y, Math.sin(a) * d, r);
                }
            }
            case "dead-limbs" -> deadLimbs(p);
            case "opening" -> openingPiece(p);
            case "fallen-limb" -> {
                double a = ph + rad(v(p, "angle", 0)), d0 = v(p, "distance", 28), len = v(p, "length", 40), r = v(p, "r", 2.8);
                double x0 = Math.cos(a) * d0, z0 = Math.sin(a) * d0, bb = a + (random.nextDouble() - .5) * 1.2;
                double x1 = x0 + Math.cos(bb) * len, z1 = z0 + Math.sin(bb) * len;
                tube(x0, r * .8, z0, r, x1, r * .5, z1, r * .55, FALLEN, 0);
                for (int k = 0; k < 3; k++) {
                    double t = .3 + .2 * k, sx = x0 + (x1 - x0) * t, sz = z0 + (z1 - z0) * t, sa = bb + (k % 2 == 0 ? 1.2 : -1.3);
                    tube(sx, r, sz, r * .4, sx + Math.cos(sa) * 6, r + 3 + k, sz + Math.sin(sa) * 6, .6, FALLEN, 0);
                }
            }
            case "nests" -> nests(n(p, "count", 3), v(p, "from", height * .2), v(p, "to", height * .5));
            case "snow" -> {
                double p0 = v(p, "chance", .85);
                for (int y = (int) v(p, "from", height * .3); y < height - 1; y++) for (int x = -extent; x < extent; x++) for (int z = -extent; z < extent; z++) {
                    int i = index(x, y, z);
                    if ((grid[i] == LEAF || wood(grid[i])) && grid[index(x, y + 1, z)] == EMPTY && hash(x, y, z, 130) < p0) grid[index(x, y + 1, z)] = SNOW;
                }
            }
            case "whorls" -> whorls(p);
            case "stubs" -> {
                for (int y = (int) v(p, "from", 24); y < v(p, "to", height * .36) && y <= spineTop; y += (int) Math.max(2, v(p, "step", 5))) for (int k = 0; k < 2; k++) {
                    double a = random.nextDouble() * TAU, r = spineR[y], l = v(p, "length", 6);
                    double x0 = spineX[y] + Math.cos(a) * r * .8, z0 = spineZ[y] + Math.sin(a) * r * .8;
                    tube(x0, y, z0, 1.2, x0 + Math.cos(a) * l, y - l * .4, z0 + Math.sin(a) * l, .6, BARK, 0);
                }
            }
            case "leaders" -> leaders(p);
            case "snag-top" -> {
                int top = spineTop, len = (int) v(p, "length", 16);
                clearLeaves(spineX[top - len], top - len, spineZ[top - len], spineX[top], top + 2, spineZ[top], v(p, "radius", 7));
            }
            case "torch-stems" -> torchStems(p);
            case "torch-crown" -> torchCrown(p);
            case "leaf-bands" -> {
                double from = v(p, "from", height * .13), low = v(p, "low", .36), high = v(p, "high", .70);
                for (int y = 0; y < height; y++) for (int x = -extent; x < extent; x++) for (int z = -extent; z < extent; z++) {
                    int i = index(x, y, z); if (grid[i] != LEAF) continue;
                    double t = (y - from) / (height - from) + .16 * (noise(x * .08, y * .08, z * .08, 140) - .5);
                    grid[i] = t < low ? LEAF2 : t < high ? LEAF : LEAF3;
                }
            }
            case "stem-cluster" -> stemCluster(p);
            case "lattice" -> lattice(p);
            case "plates" -> plates(p);
            case "legs" -> legs(p);
            case "caps" -> caps(p);
            case "spiral-shelves" -> spiralShelves(p);
            case "tiers" -> tiers(p);
            case "skirt" -> {
                int ring = spineY(v(p, "height", height * .42));
                double width = v(p, "width", 12), fall = v(p, "fall", .7), base = spineR[ring];
                for (double r = base; r < base + width; r += .5)
                    for (double a = 0; a < TAU; a += .6 / r) {
                        double ragged = 2 * (noise(Math.cos(a) * 3, Math.sin(a) * 3, 0, 170) - .5);
                        if (r > base + width * .75 + width * .25 * ragged) continue;
                        int y = (int) Math.round(ring - (r - base) * fall);
                        int x = (int) Math.floor(spineX[ring] + Math.cos(a) * r), z = (int) Math.floor(spineZ[ring] + Math.sin(a) * r);
                        put(x, y, z, LOG); put(x, y + 1, z, LOG);
                    }
            }
            case "foot-bark" -> footBark(p);
            case "spots" -> {
                double from = v(p, "from", height * .5), th = v(p, "threshold", .74);
                for (int x = -extent; x < extent; x++) for (int z = -extent; z < extent; z++)
                    for (int y = height - 1; y > from; y--) {
                        byte bl = grid[index(x, y, z)];
                        if (bl == EMPTY) continue;
                        if (bl == LEAF && noise(x * .22, y * .22, z * .22, 171) > th) grid[index(x, y, z)] = SPOT;
                        break;
                    }
            }
            case "brackets" -> {
                double[] from = span(p, "from", 38, height * .38);
                for (int k = 0, c = n(p, "count", 6); k < c; k++) {
                    int y = spineY(from[0] + (from[1] - from[0]) * random.nextDouble());
                    double a = random.nextDouble() * TAU, r = spineR[y];
                    capG(spineX[y] + Math.cos(a) * (r + 2), y, spineZ[y] + Math.sin(a) * (r + 2), v(p, "size", 6), 1, v(p, "thickness", 2),
                            .25, 0, 0, 0, .07, 0, .08, LEAF, .05, .36);
                }
            }
            case "up-vines" -> {
                for (int k = 0, c = n(p, "count", 40); k < c; k++) {
                    double a = random.nextDouble() * TAU, d = v(p, "distance", 30);
                    int x = (int) Math.floor(Math.cos(a) * d), z = (int) Math.floor(Math.sin(a) * d), len = (int) v(p, "length", 10);
                    for (int y = 0; y < len; y++) if (inBounds(x, y, z) && grid[index(x, y, z)] == EMPTY) grid[index(x, y, z)] = UPVINE; else break;
                }
            }
            case "aerial-roots" -> aerialRoots(n(p, "count", 20), "mangrove".equals(w(p, "style", "wood")));
            case "moss" -> moss(v(p, "threshold", .66), v(p, "to", height * .6));
            case "trunk-vines" -> trunkVines(v(p, "density", .25));
            case "drapes" -> {
                double[] len = span(p, "length", 1, 5);
                drapes(block(w(p, "block", "leaves")), v(p, "chance", .1), (int) len[0], (int) len[1], v(p, "from", .5), b(p, "beside", false),
                        v(p, "clump", 0), v(p, "clear", 0));
            }
            case "ground-cover" -> {
                byte m = block(w(p, "block", "carpet"));
                double r0 = v(p, "from", 10), r1 = v(p, "to", radius), chance = v(p, "chance", .5);
                for (int x = -extent; x < extent; x++) for (int z = -extent; z < extent; z++) {
                    double d = Math.hypot(x, z);
                    if (d < r0 || d > r1 || grid[index(x, 0, z)] != EMPTY) continue;
                    if (hash(x, 0, z, 160 + salt) < chance * (.5 + noise(x * .08, 0, z * .08, 161 + salt))) grid[index(x, 0, z)] = m;
                }
            }
            case "mound" -> {
                double r = v(p, "radius", 30), slope = v(p, "slope", 3.5), dirt = v(p, "dirt", 4);
                for (int y = 0, h = (int) v(p, "height", 7); y < h; y++) for (int x = -extent; x < extent; x++) for (int z = -extent; z < extent; z++)
                    if (Math.hypot(x, z) < r - y * slope && grid[index(x, y, z)] == EMPTY && hash(x, y, z, 180) < .9) grid[index(x, y, z)] = y < dirt ? RDIRT : MOSSB;
            }
            case "leaf-mix" -> {
                double share = v(p, "share", .4), patch = v(p, "patch", 0);
                for (int y = 0; y < height; y++) for (int x = -extent; x < extent; x++) for (int z = -extent; z < extent; z++) {
                    int i = index(x, y, z);
                    if (grid[i] != LEAF) continue;
                    // patches: flowering leaves gather in clumps big enough to read from a distance
                    double u = patch > 0 ? .65 * noise(x / patch, y / patch, z / patch, 181) + .35 * hash(x, y, z, 182) : hash(x, y, z, 182);
                    if (u > 1 - share * (patch > 0 ? .78 : 1) - (patch > 0 ? .11 : 0)) grid[i] = LEAF2;
                }
            }
            case "cocoa" -> {
                int from = (int) v(p, "from", 20), to = (int) v(p, "to", spineTop - 30);
                for (int i = 0, c = n(p, "count", 200); i < c && to > from; i++) {
                    int y = from + random.nextInt(to - from); double a = random.nextDouble() * TAU;
                    for (double d = 18; d > 6; d -= .5) {
                        int x = (int) Math.floor(Math.cos(a) * d), z = (int) Math.floor(Math.sin(a) * d);
                        if (!inBounds(x, y, z) || !wood(grid[index(x, y, z)])) continue;
                        int x2 = (int) Math.floor(Math.cos(a) * (d + 1)), z2 = (int) Math.floor(Math.sin(a) * (d + 1));
                        if (inBounds(x2, y, z2) && grid[index(x2, y, z2)] == EMPTY && Math.abs(x2 - x) + Math.abs(z2 - z) == 1) grid[index(x2, y, z2)] = COCOA;
                        break;
                    }
                }
            }
            case "hearts" -> {
                for (int k = 0, c = n(p, "count", 3); k < c; k++) {
                    int y = spineY(v(p, "from", 20) + k * v(p, "step", 18)); double a = ph + rad(v(p, "angle", 115)) + k * 2.1, r = spineR[y];
                    int x = (int) Math.floor(spineX[y] + Math.cos(a) * (r - 1)), z = (int) Math.floor(spineZ[y] + Math.sin(a) * (r - 1));
                    for (int dy = 0; dy < 2; dy++) if (inBounds(x, y + dy, z)) grid[index(x, y + dy, z)] = HEART;
                }
            }
            case "scaffold" -> scaffold(p);
            case "strands" -> strands(p);
            case "root-drops" -> rootDrops(p);
            case "loops" -> loops(p);
            case "bark" -> barkPass();
            default -> throw new IllegalStateException("piece " + p.type());
        }
    }

    // ------------------------------------------------------------------ pieces
    private void stemPiece(Piece p) {
        List<Double> base = nums(p, "base"), to = nums(p, "to");
        double bx = base.size() > 1 ? base.get(0) : 0, bz = base.size() > 1 ? base.get(1) : 0;
        int y0 = (int) Math.round(v(p, "from", 0)), y1 = (int) Math.round(v(p, "top"));
        double tx, tz;
        if (to.size() > 1) { tx = to.get(0); tz = to.get(1); }
        else { double l = v(p, "lean", 0); tx = bx + lean(l); tz = bz + lean(l); }
        boolean record = b(p, "spine", spineTop < 0);
        stem(bx, bz, y0, Math.min(height - 1, y1), tx, tz, v(p, "r0"), v(p, "r1"), v(p, "flare", 0), Math.max(1, v(p, "flare-length", 6)),
                v(p, "taper", 1), n(p, "lobes", 5), v(p, "lobe-amp", .1), v(p, "twist", 0), v(p, "gnarl", 0), v(p, "fissure", 0),
                b(p, "hollow", false), record, salt);
    }

    private void limbs(Piece p) {
        double sweep = v(p, "sweep", .3), droop = v(p, "droop", 0), along = v(p, "dome-along", .9), lift = v(p, "dome-lift", 0);
        double jitter = rad(v(p, "jitter", 17)), rj = v(p, "reach-jitter", 0);
        List<Piece> list = entries(p);
        int count = list.isEmpty() ? n(p, "count", 6) : list.size();
        for (int k = 0; k < count; k++) {
            Piece e = list.isEmpty() ? p : list.get(k);
            double a = ph + rad(v(e, "angle", 0)) + (list.isEmpty() ? k * TAU / count : 0) + (random.nextDouble() - .5) * jitter;
            double dist = v(e, "reach", radius * .5) * (1 + rj * (random.nextDouble() - .5)), yt = v(e, "tip", height * .5);
            int ys = (int) Math.round(v(e, "start", height * .4));
            majorLimb(a, ys, dist, yt, sweep, droop, salt * 16 + k);
            double rx = e.has("dome-rx") ? v(e, "dome-rx") : v(p, "dome-rx", 0), ry = e.has("dome-ry") ? v(e, "dome-ry") : v(p, "dome-ry", 0);
            if (rx > 0 && ry > 0) domes.add(new double[]{Math.cos(a) * dist * along, yt + lift, Math.sin(a) * dist * along, rx, ry});
            if (b(e, "lead", false)) lead = new double[]{Math.cos(a) * dist, yt, Math.sin(a) * dist, a};
        }
    }

    /**
     * Heavy scaffold limbs drawn as solid wood (not left to the twig growth): each limb leaves the trunk (or a given
     * origin), rises to its tip and forks again; every branch end carries a cluster of overlapping crown domes of
     * different sizes, so the crown is one broad, lumpy mass on visible heavy wood.
     */
    private void scaffold(Piece p) {
        double rise = v(p, "rise", .45), forkAt = v(p, "fork-at", .55), spread = rad(v(p, "fork-spread", 35)), forkReach = v(p, "fork-reach", .5);
        double forkRise = v(p, "fork-rise", .12), jitter = rad(v(p, "jitter", 12));
        int subs = n(p, "sub-domes", 4);
        List<Piece> list = entries(p);
        for (int j = 0; j < list.size(); j++) {
            Piece e = list.get(j);
            double a = ph + rad(v(e, "angle", 0)) + (random.nextDouble() - .5) * jitter;
            double reach = v(e, "reach", radius * .5), tip = v(e, "tip", height * .5), r0 = v(e, "r0", 5), r1 = v(e, "r1", 1.5);
            List<Double> o = nums(e, "origin");
            double[] p0;
            if (o.size() >= 3) p0 = new double[]{o.get(0), o.get(1), o.get(2)};
            else { int ys = spineY(v(e, "start", height * .22)); p0 = new double[]{spineX[ys] + Math.cos(a) * spineR[ys] * .45, ys, spineZ[ys] + Math.sin(a) * spineR[ys] * .45}; }
            double cx = Math.cos(a), cz = Math.sin(a);
            double[] p3 = {p0[0] + cx * reach, tip, p0[2] + cz * reach};
            double[] p1 = {p0[0] + cx * reach * .30, p0[1] + (tip - p0[1]) * rise, p0[2] + cz * reach * .30};
            double[] p2 = {p3[0] - cx * reach * .25, tip - (tip - p0[1]) * .08, p3[2] - cz * reach * .25};
            int forks = n(e, "forks", 2);
            double rx = e.has("dome-rx") ? v(e, "dome-rx") : v(p, "dome-rx", radius * .2), ry = e.has("dome-ry") ? v(e, "dome-ry") : v(p, "dome-ry", height * .06);
            double subSpread = v(p, "sub-spread", .7), subSize = v(p, "sub-size", .55);
            if (forks <= 0) {
                bezierTube(p0, p1, p2, p3, r0, r1, LOG);
                seedLimb(p0, p1, p2, p3, salt * 16 + j);
                domeCluster(p3, rx, ry, subs, subSpread, subSize);
                continue;
            }
            // the limb up to its fork, then the branches
            double[] q = bezier(p0, p1, p2, p3, forkAt);
            double[] h1 = bezier(p0, p1, p2, p3, forkAt * .35), h2 = bezier(p0, p1, p2, p3, forkAt * .7);
            double rq = r0 + (r1 - r0) * forkAt * .6;
            bezierTube(p0, h1, h2, q, r0, rq, LOG);
            double clump = v(p, "fork-leaves", 0);
            if (clump > 0) cluster(q[0], q[1] + 1, q[2], clump, .7, 0); // an epiphyte clump in the fork
            seedLimb(p0, h1, h2, q, salt * 16 + j);
            double rest = reach * (1 - forkAt) + reach * forkReach;
            for (int k = 0; k < forks; k++) {
                double b = a + (forks == 1 ? 0 : (k / (double) (forks - 1) - .5) * 2 * spread) + (random.nextDouble() - .5) * jitter;
                double len = rest * (.75 + .5 * random.nextDouble());
                double ty = tip + (random.nextDouble() - .3) * height * forkRise;
                double[] e3 = {q[0] + Math.cos(b) * len, Math.min(height - 4, ty), q[2] + Math.sin(b) * len};
                double[] e1 = {q[0] + Math.cos(b) * len * .35, q[1] + (e3[1] - q[1]) * .6, q[2] + Math.sin(b) * len * .35};
                double[] e2 = {e3[0] - Math.cos(b) * len * .25, e3[1] - 2, e3[2] - Math.sin(b) * len * .25};
                bezierTube(q, e1, e2, e3, rq * .75, r1, LOG);
                seedLimb(q, e1, e2, e3, salt * 16 + j * 4 + k + 200);
                domeCluster(e3, rx * (.8 + .4 * random.nextDouble()), ry * (.8 + .4 * random.nextDouble()), subs, subSpread, subSize);
            }
        }
    }

    /** A main dome and smaller overlapping ones around it: a lumpy crown mass instead of one smooth ellipsoid. */
    private void domeCluster(double[] c, double rx, double ry, int subs, double spread, double size) {
        domes.add(new double[]{c[0], c[1] + ry * .3, c[2], rx, ry});
        for (int i = 0; i < subs; i++) {
            double a = random.nextDouble() * TAU, d = rx * spread * (.4 + .6 * random.nextDouble());
            double s = size * (.6 + .8 * random.nextDouble());
            domes.add(new double[]{c[0] + Math.cos(a) * d, c[1] + ry * (random.nextDouble() * 1.2 - .2), c[2] + Math.sin(a) * d, rx * s, ry * s * 1.1});
        }
    }

    private void sagLimbs(Piece p) {
        int fork = (int) Math.round(v(p, "fork", height * .17));
        double rise = v(p, "rise", .16), r0 = v(p, "r0", 6), r1 = v(p, "r1", 1.6);
        List<Piece> list = entries(p);
        for (int j = 0; j < list.size(); j++) {
            Piece e = list.get(j);
            double a = ph + rad(v(e, "angle", 0)) + (random.nextDouble() - .5) * .3, dist = v(e, "reach", radius * .8);
            int ys = spineY(fork - 4 + random.nextInt(10));
            double cx = Math.cos(a), cz = Math.sin(a);
            double[] p0 = {spineX[ys] + cx * spineR[ys] * .4, ys, spineZ[ys] + cz * spineR[ys] * .4};
            double[] p1 = {cx * dist * .35, ys + dist * rise, cz * dist * .35}, p2 = {cx * dist * .72, ys + dist * rise * .375, cz * dist * .72};
            double[] p3 = {cx * dist, Math.max(6, v(e, "tip", height * .1)), cz * dist};
            seedLimb(p0, p1, p2, p3, salt * 16 + j);
            bezierTube(p0, p1, p2, p3, r0, r1, LOG);
            if (j % 2 == 0) { double[] q = bezier(p0, p1, p2, p3, .72); domes.add(new double[]{q[0], q[1] + v(p, "mid-dome-lift", 9), q[2], v(p, "mid-dome-rx", radius * .19), v(p, "mid-dome-ry", height * .06)}); }
            domes.add(new double[]{p3[0] * .97, p3[1] + v(p, "tip-dome-lift", 10), p3[2] * .97, v(p, "tip-dome-rx", radius * .22), v(p, "tip-dome-ry", height * .07)});
        }
    }

    /** Union of noisy ellipsoid mantles with a flatter underside. */
    private Envelope domeEnvelope(double lump, double shell, int s) {
        List<double[]> ds = List.copyOf(domes);
        return (x, y, z) -> {
            double nn = lump * (noise(x * .06, y * .06, z * .06, s) - .5);
            for (double[] d : ds) {
                double dx = (x - d[0]) / d[3], dy = (y - d[1]) / d[4], dz = (z - d[2]) / d[3];
                if (dy < 0) dy *= 1.5;
                double q = dx * dx + dy * dy + dz * dz;
                if (q <= 1 + nn && q >= shell + nn) return true;
            }
            return false;
        };
    }

    private void deadLimbs(Piece p) {
        boolean atLead = "lead".equals(w(p, "anchor", "trunk")) && lead != null;
        for (int k = 0, c = n(p, "count", 1); k < c; k++) {
            double x0, y0, z0, a;
            if (atLead) { x0 = lead[0]; z0 = lead[2]; y0 = v(p, "from", lead[1]); a = lead[3] + rad(v(p, "angle", 34)); }
            else {
                int y = spineY(v(p, "from", height * .46) + k * v(p, "step", height * .05));
                x0 = spineX[y]; y0 = y; z0 = spineZ[y];
                a = ph + rad(v(p, "angle", 63)) + k * rad(v(p, "angle-step", 97)) + random.nextDouble() * .5;
            }
            deadLimb(x0, y0, z0, a, rad(v(p, "up", 60)), v(p, "length", height * .15), v(p, "r0", 2.2), n(p, "forks", 2));
        }
    }

    private void deadLimb(double x0, double y0, double z0, double a, double up, double len, double r0, int forks) {
        double x1 = x0 + Math.cos(a) * len * Math.cos(up), z1 = z0 + Math.sin(a) * len * Math.cos(up), y1 = Math.min(height - 2, y0 + len * Math.sin(up));
        clearLeaves(x0, y0, z0, x1, y1, z1, r0 + 2.5);
        tube(x0, y0, z0, r0, x1, y1, z1, Math.max(.6, r0 * .45), BARK, 0);
        if (forks > 0) for (int k = 0; k < 2; k++)
            deadLimb(x1, y1, z1, a + (k == 0 ? .7 : -.8) + (random.nextDouble() - .5) * .4, Math.min(1.4, up + (random.nextDouble() - .3) * .5), len * .55, Math.max(.6, r0 * .5), forks - 1);
    }

    private void openingPiece(Piece p) {
        double a = ("tree".equals(w(p, "relative", "facing")) ? ph : facing) + rad(v(p, "angle", 0));
        int y0 = (int) Math.round(v(p, "from", 0)), y1 = (int) Math.round(v(p, "to"));
        double hw = v(p, "width");
        String shape = w(p, "shape", "rect");
        byte lining = "charred".equals(w(p, "lining", "none")) ? CHAR1 : EMPTY;
        int span = Math.max(1, y1 - y0);
        for (int y = Math.max(0, y0); y <= y1 && y <= spineTop; y++) {
            double u = (y - y0) / (double) span, h = switch (shape) {
                case "arch" -> u < .6 ? hw : hw * Math.sqrt(Math.max(0, (1.0 + .5 / span - u) / (.4 + .5 / span)));
                case "taper" -> hw * Math.pow(Math.max(0, 1 - u), .8);
                default -> hw;
            };
            if (h <= 0) continue;
            double rt = spineR[y];
            for (int x = (int) Math.floor(spineX[y] - rt - 6); x <= spineX[y] + rt + 6; x++)
                for (int z = (int) Math.floor(spineZ[y] - rt - 6); z <= spineZ[y] + rt + 6; z++) {
                    if (!inBounds(x, y, z)) continue;
                    double px = x - spineX[y], pz = z - spineZ[y], d = Math.hypot(px, pz);
                    if (d < rt * .4) continue;
                    double ang = Math.atan2(pz, px), da = Math.abs(Math.atan2(Math.sin(ang - a), Math.cos(ang - a)));
                    int i = index(x, y, z);
                    if (!wood(grid[i])) continue;
                    if (da * d <= h) grid[i] = EMPTY;
                    else if (lining != EMPTY && da * d <= h + 1.6 && hash(x, y, z, 120) < .7) grid[i] = hash(x, y, z, 121) < .75 ? lining : CHAR2;
                }
            // a charred door: the inside of the hollow behind it is burnt dark too, so the opening reads as a door
            if (lining != EMPTY) for (int x = (int) Math.floor(spineX[y] - rt); x <= spineX[y] + rt; x++)
                for (int z = (int) Math.floor(spineZ[y] - rt); z <= spineZ[y] + rt; z++) {
                    if (!inBounds(x, y, z) || !wood(grid[index(x, y, z)])) continue;
                    if (Math.hypot(x - spineX[y], z - spineZ[y]) > rt * .8) continue;
                    boolean inner = at(x + 1, y, z) == EMPTY || at(x - 1, y, z) == EMPTY || at(x, y, z + 1) == EMPTY || at(x, y, z - 1) == EMPTY;
                    if (inner) grid[index(x, y, z)] = hash(x, y, z, 122) < .7 ? CHAR2 : CHAR1;
                }
        }
    }

    private void nests(int count, double yLo, double yHi) {
        List<Integer> c = new ArrayList<>();
        for (int i = 0; i < nodes; i++) if (!nhidden[i] && nr[i] >= 1 && nr[i] <= 2.6 && ny[i] >= yLo && ny[i] <= yHi) c.add(i);
        java.util.Collections.shuffle(c, random);
        for (int k = 0; k < Math.min(count, c.size()); k++) {
            int i = c.get(k), x = (int) Math.floor(nx[i]), z = (int) Math.floor(nz[i]);
            for (int y = (int) Math.floor(ny[i]); y > 2; y--) if (inBounds(x, y, z) && grid[index(x, y, z)] == EMPTY) {
                if (wood(at(x, y + 1, z))) grid[index(x, y, z)] = NEST;
                break;
            }
        }
    }

    private void whorls(Piece p) {
        int yb = (int) v(p, "from", height * .36), top = spineTop - (int) v(p, "top-gap", 12), whorl = 0, own = 1;
        int spacing = (int) Math.max(3, v(p, "spacing", 7)), stagger = (int) Math.max(1, v(p, "stagger", 5));
        double skip = v(p, "skip", .22), missing = v(p, "missing", .18), rc = v(p, "reach", radius - 4);
        double[] branches = span(p, "branches", 5, 8);
        leafHoles = .09;
        for (int y = yb; y < top; y += spacing, whorl++) {
            double rel = (y - yb) / (double) Math.max(1, top - yb);
            if (rel > .1 && rel < .85 && random.nextDouble() < skip) continue;
            double env = rc * Math.pow(1 - rel, .85) * (.8 + .35 * random.nextDouble());
            int nb = (int) Math.round(branches[0] + (branches[1] - branches[0]) * random.nextDouble());
            double base = whorl * 2.4 + random.nextDouble();
            for (int j = 0; j < nb; j++) {
                if (random.nextDouble() < missing) continue;
                double a = base + j * TAU / nb + (random.nextDouble() - .5) * .7, len = env * (.6 + .5 * random.nextDouble());
                int yy = Math.min(spineTop - 2, y + random.nextInt(stagger));
                spruceBranch(yy, a, len, rel, own); own = own % 120 + 1;
            }
        }
    }

    private void leaders(Piece p) {
        int count = n(p, "count", 3), own = 9;
        double[] start = span(p, "start", height * .60, height * .63), top = span(p, "top", height * .92, height * .97);
        for (int k = 0; k < count; k++) {
            double a = ph + (k == 0 ? 0 : k * TAU / count + (random.nextDouble() - .5) * .6);
            int y0 = spineY(start[0] + (start[1] - start[0]) * random.nextDouble() + k * height * .05);
            int y1 = (int) (top[0] + (top[1] - top[0]) * random.nextDouble() - (k == count - 1 && count > 1 ? v(p, "lower-last", height * .07) : 0));
            spire(spineX[y0] + Math.cos(a) * spineR[y0] * .5, y0, spineZ[y0] + Math.sin(a) * spineR[y0] * .5, a, v(p, "out", 15), Math.min(height - 3, y1), v(p, "radius", radius * .3), own);
            own = own % 100 + 9;
        }
    }

    private void spire(double x0, int y0, double z0, double a, double out, int y1, double rMax, int own) {
        double cx = Math.cos(a), cz = Math.sin(a), bx = x0 + cx * out, bz = z0 + cz * out;
        int yk = y0 + (int) (out * .8);
        tube(x0, y0, z0, 3.2, bx, yk, bz, 2.6, LOG, 0);
        tube(bx, yk, bz, 2.6, bx, y1, bz, 1.0, LOG, 0);
        for (int y = yk + 4; y < y1 - 3; y += 5) {
            double rel = (y - yk) / (double) Math.max(1, y1 - yk), env = rMax * Math.pow(1 - rel, .9) + 2;
            int nb = 5 + random.nextInt(3); double base = random.nextDouble() * TAU;
            for (int j = 0; j < nb; j++) {
                double bb = base + j * TAU / nb + (random.nextDouble() - .5) * .6, len = env * (.6 + .4 * random.nextDouble());
                double ex = bx + Math.cos(bb) * len, ez = bz + Math.sin(bb) * len, ey = y - len * .3;
                tube(bx, y, bz, 1.0, ex, ey, ez, .7, LOG, 0);
                tube(bx + Math.cos(bb) * 2, y, bz + Math.sin(bb) * 2, 2.0, ex, ey, ez, 1.5, LEAF, own);
                double m = len * .55;
                for (int sg = -1; sg <= 1; sg += 2)
                    tube(bx + Math.cos(bb) * m, y - m * .3, bz + Math.sin(bb) * m, 1.3, bx + Math.cos(bb) * m + Math.cos(bb + sg * 1.2) * m * .5, y - m * .5,
                            bz + Math.sin(bb) * m + Math.sin(bb + sg * 1.2) * m * .5, 1.0, LEAF, own);
            }
            own = own % 120 + 1;
        }
        tube(bx, y1 - 7, bz, 2.4, bx, Math.min(height - 2, y1 + 1), bz, .8, LEAF, own);
    }

    private void torchStems(Piece p) {
        List<Double> tops = nums(p, "tops"), angles = nums(p, "angles");
        int count = tops.size();
        double[] spread = span(p, "spread", 14, 17);
        torchX = new double[count][height]; torchZ = new double[count][height]; torchTop = new int[count];
        spine(v(p, "foot-radius", 12.5), (int) (tops.stream().mapToDouble(Double::doubleValue).max().orElse(height * .9)));
        for (int s = 0; s < count; s++) {
            double a = ph + rad(s < angles.size() ? angles.get(s) : s * 360.0 / count), b0 = s == 0 ? 0 : 6.5;
            double b1 = s == 0 ? 3 : spread[0] + (spread[1] - spread[0]) * random.nextDouble();
            torchTop[s] = Math.min(height - 4, (int) Math.round(tops.get(s)));
            for (int y = 0; y <= torchTop[s]; y++) {
                double u = y / (double) torchTop[s], wgt = Math.pow(u, .7), bb = b0 + (b1 - b0) * wgt;
                torchX[s][y] = Math.cos(a) * bb; torchZ[s][y] = Math.sin(a) * bb;
                strand(torchX[s][y], torchZ[s][y], y, (s == 0 ? v(p, "r-centre", 6.4) : v(p, "r", 5.0)) * Math.pow(1 - u, .8) + 1.2, 11 + s);
            }
        }
        double fr = v(p, "foot-radius", 12.5);
        for (int y = 0, fh = (int) v(p, "foot-height", 14); y < fh; y++) {
            double r = fr - y * (fr - 6) / fh + 1.2 * Math.exp(-y / 3.0);
            for (int x = (int) -r - 1; x <= r + 1; x++) for (int z = (int) -r - 1; z <= r + 1; z++)
                if (Math.hypot(x, z) <= r + .8 * (noise(x * .3, y * .2, z * .3, 15) - .5)) put(x, y, z, LOG);
        }
    }

    private void torchCrown(Piece p) {
        if (torchX == null) return;
        int count = torchTop.length, limbsPer = n(p, "limbs", 7);
        double from = v(p, "from", height * .14), flameStart = v(p, "flame-start", .45);
        for (int s = 0; s < count; s++) {
            int prev = -1;
            for (int y = (int) from; y <= torchTop[s]; y += 3) { prev = addNode(torchX[s][y], y, torchZ[s][y], prev, 40 + s, true); nhidden[prev] = true; nt[prev] = y / (double) torchTop[s]; }
            for (int j = 0; j < limbsPer; j++) {
                double f0 = s == 0 ? from : Math.max(from, torchTop[s] * flameStart);
                int ys = (int) (f0 + 2 + (torchTop[s] - 12 - f0 - 2) * j / (double) Math.max(1, limbsPer - 1));
                ys = Math.max(0, Math.min(torchTop[s], ys));
                double a = random.nextDouble() * TAU, out = 4 + 5 * random.nextDouble(), rise = 12 + 8 * random.nextDouble();
                double[] p0 = {torchX[s][ys], ys, torchZ[s][ys]}, p1 = {torchX[s][ys] + Math.cos(a) * out * .7, ys + rise * .15, torchZ[s][ys] + Math.sin(a) * out * .7};
                double[] p2 = {torchX[s][ys] + Math.cos(a) * out, ys + rise * .5, torchZ[s][ys] + Math.sin(a) * out}, p3 = {torchX[s][ys] + Math.cos(a) * out * .8, Math.min(torchTop[s], ys + rise), torchZ[s][ys] + Math.sin(a) * out * .8};
                seedLimb(p0, p1, p2, p3, 2 + s * 10 + j);
            }
        }
        double rc = v(p, "radius-centre", 15), ro = v(p, "radius", 12.5);
        Envelope env = (x, y, z) -> {
            for (int s = 0; s < count; s++) {
                double rad = s == 0 ? rc : ro, yb = s == 0 ? from : Math.max(from, torchTop[s] * flameStart), yt = Math.min(height - 3, torchTop[s] + 9);
                double u = (y - yb) / (yt - yb); if (u < 0 || u > 1) continue;
                int yi = (int) Math.min(torchTop[s], Math.max(0, y));
                double prof = Math.pow(Math.sin(Math.PI * Math.pow(u, .55)), .85);
                double r = Math.hypot(x - torchX[s][yi], z - torchZ[s][yi]) / (rad * Math.max(.08, prof)), q = .3 * (noise(x * .09, y * .05, z * .09, 82) - .5);
                if (r <= 1 + q && r >= .25 + q) return true;
            }
            return false;
        };
        double maxOut = 0;
        for (int s = 0; s < count; s++) maxOut = Math.max(maxOut, Math.hypot(torchX[s][torchTop[s]], torchZ[s][torchTop[s]]));
        colonize(env, from - 2, height - 3, maxOut + Math.max(rc, ro) + 4, n(p, "points", 2200), v(p, "tropism", .6), v(p, "wobble", .12));
        finishSkeleton(v(p, "limb-r", 2.6), v(p, "leaf", 3.8), v(p, "flat", .9), v(p, "holes", .07), true);
        int tip = (int) v(p, "tip", 22);
        for (int s = 0; s < count; s++) {
            int ys = Math.max(0, torchTop[s] - tip);
            tube(torchX[s][ys], ys, torchZ[s][ys], 4.5, torchX[s][torchTop[s]], Math.min(height - 2, torchTop[s] + 8), torchZ[s][torchTop[s]], 1.0, LEAF, 0);
        }
    }

    private void stemCluster(Piece p) {
        int count = n(p, "count", 7);
        double[] tops = span(p, "tops", height * .6, height * .95), reach = span(p, "reach", radius * .2, radius * .9), base = span(p, "base", 5, 8);
        // stratified tops and reaches, dealt to the stems in a seeded order: a fan, not a random heap
        int[] order = new int[count], order2 = new int[count];
        for (int i = 0; i < count; i++) { order[i] = i; order2[i] = i; }
        shuffle(order); shuffle(order2);
        double jitter = rad(v(p, "jitter", 30)), turn = rad(v(p, "turn", 0));
        int y0 = (int) v(p, "from", 4);
        for (int s = 0; s < count; s++) {
            double a = ph + s * TAU / count + (random.nextDouble() - .5) * jitter, b = base[0] + (base[1] - base[0]) * random.nextDouble();
            double ut = (order[s] + random.nextDouble()) / count, ur = (order2[s] + random.nextDouble()) / count;
            int top = Math.min(height - 3, (int) Math.round(tops[0] + (tops[1] - tops[0]) * ut));
            double d = reach[0] + (reach[1] - reach[0]) * ur;
            double bx = Math.cos(a) * b, bz = Math.sin(a) * b, tx = Math.cos(a + turn) * d, tz = Math.sin(a + turn) * d;
            stem(bx, bz, y0, top, tx, tz, v(p, "r0", 5) + s * v(p, "r0-step", 0), v(p, "r1", 1), v(p, "flare", 0), 6, 1.1, 3, .08,
                    v(p, "twist", .15), v(p, "gnarl", 1.4), .5, false, false, 30 + salt * 8 + s);
            seedChain(bx, bz, tx, tz, y0, top, (int) (top * v(p, "seed-from", .55)), salt * 16 + s);
            double along = v(p, "dome-along", .85), at = v(p, "dome-at", .86);
            double rx = v(p, "dome-rx", radius * .15), ry = v(p, "dome-ry", height * .15);
            if (rx > 0) domes.add(new double[]{bx + (tx - bx) * along, top * at + v(p, "dome-lift", 0), bz + (tz - bz) * along, rx, ry});
        }
    }

    private void shuffle(int[] a) {
        for (int i = a.length - 1; i > 0; i--) { int j = random.nextInt(i + 1), t = a[i]; a[i] = a[j]; a[j] = t; }
    }

    private void lattice(Piece p) {
        int top = Math.min(height - 4, (int) v(p, "top")), strands = n(p, "strands", 8);
        double helix = v(p, "helix", 10.5), turn = Math.max(5, v(p, "turn", 38)), r = v(p, "r", 3.0);
        int fused = (int) v(p, "fused", 26);
        double fusedR = v(p, "fused-r", 13.5);
        // lean (blocks), bend (number of half waves of an S-curve) and taper (helix radius at the top, share of the base)
        double lean = v(p, "lean", 0), bend = v(p, "bend", 1), taper = v(p, "taper", 1), leanA = ph + rad(v(p, "lean-angle", 0));
        spine(13, top);
        for (int y = 0; y < height; y++) {
            double u = Math.min(1, y / (double) Math.max(1, top));
            double off = lean * Math.sin(Math.PI * bend * u) * (bend > 1 ? 1 : u);
            spineX[y] = Math.cos(leanA) * off; spineZ[y] = Math.sin(leanA) * off;
            spineR[y] = 13 * (1 - (1 - taper) * u);
        }
        for (int s = 0; s < strands; s++) {
            double a0 = ph + s * TAU / strands, dir = s % 2 == 0 ? 1 : -1;
            for (int y = 0; y <= top; y++) {
                double u = y / (double) Math.max(1, top);
                double a = a0 + dir * y / turn, rr = helix * (1 - (1 - taper) * u) + 1.2 * Math.sin(y * .07 + s);
                double sr = y < fused ? 6.0 - y * .1 : r + .8 * Math.sin(y * .11 + s);
                strand(spineX[y] + Math.cos(a) * rr, spineZ[y] + Math.sin(a) * rr, y, sr, 50 + s);
            }
        }
        for (int y = 0; y < fused; y++) {
            int ox = (int) Math.round(spineX[y]), oz = (int) Math.round(spineZ[y]);
            for (int x = ox - 16; x <= ox + 16; x++) for (int z = oz - 16; z <= oz + 16; z++) {
                double d = Math.hypot(x - spineX[y], z - spineZ[y]);
                if (d > 8 && d < fusedR - y * .05) put(x, y, z, LOG);
            }
        }
    }

    /**
     * Thick aerial strands or roots leaving the trunk: each runs out and curves down to the ground (or to a given
     * height), thickening or thinning on the way, and may split into feet before it touches down.
     */
    private void strands(Piece p) {
        byte mat = "root".equals(w(p, "block", "wood")) ? ROOT : LOG;
        for (Piece e : entries(p)) {
            double a = ph + rad(v(e, "angle", 0));
            int ys = spineY(v(e, "from", height * .3));
            double reach = v(e, "reach", 20), to = v(e, "to", 0);
            double cx = Math.cos(a), cz = Math.sin(a);
            double[] p0 = {spineX[ys] + cx * spineR[ys] * .85, ys, spineZ[ys] + cz * spineR[ys] * .85};
            double[] p3 = {spineX[ys] + cx * (spineR[ys] + reach), to, spineZ[ys] + cz * (spineR[ys] + reach)};
            drop(p0, p3, v(e, "r0", 2.5), v(e, "r1", 2.0), n(e, "feet", 1), v(e, "sag", .35), mat, 0);
        }
    }

    /**
     * Roots dropping from the crown's limbs (mangrove): they leave a limb at an angle, curve outward or inward,
     * thicken towards the ground and often split into feet; some end in mid-air. Never one straight vertical pole.
     */
    private void rootDrops(Piece p) {
        byte mat = "root".equals(w(p, "block", "root")) ? ROOT : LOG;
        double[] h = span(p, "height", height * .3, height * .65), d = span(p, "distance", radius * .25, radius * .9);
        double air = v(p, "mid-air", .25), drift = v(p, "drift", 14), spacing = v(p, "spacing", 10);
        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < nodes; i++) {
            double dist = Math.hypot(nx[i], nz[i]);
            if (!nhidden[i] && nr[i] >= .9 && ny[i] >= h[0] && ny[i] <= h[1] && dist >= d[0] && dist <= d[1]) candidates.add(i);
        }
        java.util.Collections.shuffle(candidates, random);
        List<double[]> chosen = new ArrayList<>();
        int count = n(p, "count", 18);
        for (int i : candidates) {
            if (chosen.size() >= count) break;
            boolean near = false;
            for (double[] c : chosen) if (sq(c[0] - nx[i]) + sq(c[1] - nz[i]) < spacing * spacing) { near = true; break; }
            if (near) continue;
            chosen.add(new double[]{nx[i], nz[i]});
            double b = random.nextDouble() * TAU, dr = drift * (.3 + random.nextDouble());
            boolean midAir = random.nextDouble() < air;
            double endY = midAir ? ny[i] * (.25 + .45 * random.nextDouble()) : 0;
            double[] p0 = {nx[i], ny[i], nz[i]}, p3 = {nx[i] + Math.cos(b) * dr, endY, nz[i] + Math.sin(b) * dr};
            double r0 = .8 + random.nextDouble() * .6, r1 = midAir ? .8 : 1.4 + random.nextDouble() * 1.8;
            int feet = midAir ? 1 : 1 + random.nextInt(3);
            drop(p0, p3, r0, r1, feet, .25 + .3 * random.nextDouble(), mat, v(p, "bow", .14));
        }
    }

    /** One curved drop from p0 down to p3, splitting into {@code feet} at the last quarter. */
    private void drop(double[] p0, double[] p3, double r0, double r1, int feet, double sag, byte mat, double bowShare) {
        double dx = p3[0] - p0[0], dz = p3[2] - p0[2], dy = p0[1] - p3[1];
        // a sideways bow, so a long drop curves instead of falling as one straight pole
        double hl = Math.hypot(dx, dz), bow = bowShare <= 0 ? 0 : dy * bowShare * (.7 + .6 * random.nextDouble()) * (random.nextBoolean() ? 1 : -1);
        double bx = hl > .5 ? -dz / hl * bow : bow, bz = hl > .5 ? dx / hl * bow : 0;
        double[] p1 = {p0[0] + dx * .45 + bx * .5, p0[1] - dy * .05, p0[2] + dz * .45 + bz * .5};
        double[] p2 = {p3[0] - dx * sag * .3 + bx, p3[1] + dy * (.35 + sag * .3), p3[2] - dz * sag * .3 + bz};
        if (feet <= 1) { bezierTube(p0, p1, p2, p3, r0, r1, mat); return; }
        double[] q = bezier(p0, p1, p2, p3, .75);
        double[] h1 = bezier(p0, p1, p2, p3, .3), h2 = bezier(p0, p1, p2, p3, .55);
        double rq = r0 + (r1 - r0) * .75;
        bezierTube(p0, h1, h2, q, r0, rq, mat);
        double spread = Math.max(3, dy * .12);
        for (int k = 0; k < feet; k++) {
            double a = random.nextDouble() * TAU, s = spread * (.5 + random.nextDouble());
            double[] f3 = {p3[0] + Math.cos(a) * s, p3[1], p3[2] + Math.sin(a) * s};
            double[] f1 = {q[0] + (f3[0] - q[0]) * .3, q[1] - (q[1] - f3[1]) * .2, q[2] + (f3[2] - q[2]) * .3};
            double[] f2 = {f3[0], f3[1] + (q[1] - f3[1]) * .35, f3[2]};
            bezierTube(q, f1, f2, f3, rq * .7, Math.max(.8, r1 * .7), mat);
        }
    }

    /**
     * Old, dark, fissured bark at the foot of the trunk (an old birch): bark on the surface below {@code to} becomes the
     * palette's spot block in vertical streaks, densest at the ground and thinning out upwards.
     */
    private void footBark(Piece p) {
        double to = v(p, "to", 18), share = v(p, "share", .55);
        for (int y = 0; y < Math.min(height, to); y++) {
            double want = share * Math.pow(1 - y / to, .8);
            for (int x = -extent; x < extent; x++) for (int z = -extent; z < extent; z++) {
                byte b = grid[index(x, y, z)];
                if (b != LOG && b != BARK) continue;
                if (at(x + 1, y, z) != EMPTY && at(x - 1, y, z) != EMPTY && at(x, y, z + 1) != EMPTY && at(x, y, z - 1) != EMPTY) continue;
                if (noise(x * .45, y * .07, z * .45, 177) < want) grid[index(x, y, z)] = SPOT;
            }
        }
    }

    /** Woody lianas hanging in sagging curves between two limbs of about the same height. */
    private void loops(Piece p) {
        double[] h = span(p, "height", height * .3, height * .8), span = span(p, "span", 12, 40);
        double sag = v(p, "sag", .35), r = v(p, "r", .8);
        List<Integer> limbs = new ArrayList<>();
        for (int i = 0; i < nodes; i++) if (!nhidden[i] && nr[i] >= 1.0 && ny[i] >= h[0] && ny[i] <= h[1]) limbs.add(i);
        if (limbs.size() < 2) return;
        for (int k = 0, c = n(p, "count", 12), tries = 0; k < c && tries < c * 40; tries++) {
            int i = limbs.get(random.nextInt(limbs.size())), j = limbs.get(random.nextInt(limbs.size()));
            double dist = Math.hypot(nx[i] - nx[j], nz[i] - nz[j]);
            if (dist < span[0] || dist > span[1] || Math.abs(ny[i] - ny[j]) > 12) continue;
            double drop = dist * sag * (.6 + .8 * random.nextDouble());
            double lx = nx[i], ly = ny[i], lz = nz[i];
            for (int s = 1; s <= 24; s++) {
                double t = s / 24.0;
                double x = nx[i] + (nx[j] - nx[i]) * t, z = nz[i] + (nz[j] - nz[i]) * t, y = ny[i] + (ny[j] - ny[i]) * t - drop * 4 * t * (1 - t);
                tube(lx, ly, lz, r, x, y, z, r, LOG, 0);
                lx = x; ly = y; lz = z;
            }
            k++;
        }
    }

    private void plates(Piece p) {
        int fork = spineY(v(p, "fork", height * .10));
        double lean = ph + rad(v(p, "lean-angle", 36)), shift = v(p, "shift", radius * .12), knee = v(p, "knee", .45);
        double sr0 = v(p, "stem-r0", 5), sr1 = v(p, "stem-r1", 2), thick = v(p, "thickness", 4.5), holes = v(p, "holes", .10), topScale = v(p, "top-scale", .55);
        int spokes = n(p, "spokes", 9);
        for (Piece e : entries(p)) {
            double a = lean + rad(v(e, "angle", 0)) + (random.nextDouble() - .5) * .3, d = v(e, "offset", radius * .4), y = v(e, "height", height * .5);
            double tx = Math.cos(a) * d + Math.cos(lean) * shift, tz = Math.sin(a) * d + Math.sin(lean) * shift;
            double kx = Math.cos(a + .9) * d * knee, kz = Math.sin(a + .9) * d * knee;
            double[] p0 = {spineX[fork], fork, spineZ[fork]}, p1 = {kx, fork + (y - fork) * .45, kz}, p2 = {tx * .8, y - 14, tz * .8}, p3 = {tx, y - 3, tz};
            bezierTube(p0, p1, p2, p3, sr0, sr1, LOG);
            double rc = v(e, "radius", radius * .4);
            for (int k = 0; k < spokes; k++) {
                double bb = k * TAU / spokes + random.nextDouble() * .3;
                tube(tx, y - 3, tz, 1.6, tx + Math.cos(bb) * rc * .8, y - 1, tz + Math.sin(bb) * rc * .8, .8, LOG, 0);
            }
            capG(tx, y, tz, rc, 1.5, thick, 0, 0, 0, 0, 0, 0, 0, LEAF, holes, .30);
            if (topScale > 0) capG(tx + Math.cos(a) * rc * .2, y + 4, tz + Math.sin(a) * rc * .2, rc * topScale, 1, Math.max(2, thick - 1.5), 0, 0, 0, 0, 0, 0, 0, LEAF, holes + .02, .30);
        }
    }

    private void legs(Piece p) {
        int count = n(p, "count", 4), top = (int) v(p, "top", 28), gateH = (int) v(p, "gate-height", 18);
        double out = v(p, "out", 15), to = v(p, "to", 8), gate = v(p, "gate-radius", 6);
        for (int k = 0; k < count; k++) {
            double a = ph + k * TAU / count + (random.nextDouble() - .5) * .3;
            stem(Math.cos(a) * out, Math.sin(a) * out, 0, top, Math.cos(a) * to, Math.sin(a) * to, v(p, "r0", 8.5), v(p, "r1", 7), 4, 6, 1.1, 5, .2, .3, 1.5, 1.2, false, false, 60 + k);
            // each leg spreads its own buttress roots outward, so the gate between the legs stays open
            double[] reach = span(p, "root-reach", 14, 30);
            for (int j = 0, rc = n(p, "roots", 3); j < rc; j++) {
                double b = a + (j - (rc - 1) / 2.0) * .55 + (random.nextDouble() - .5) * .3, lr = v(p, "r0", 8.5) * .8;
                root(Math.cos(a) * out + Math.cos(b) * lr, 3 + random.nextInt(5), Math.sin(a) * out + Math.sin(b) * lr, b,
                        (reach[0] + (reach[1] - reach[0]) * random.nextDouble()) * scale * rootFactor, 4.5, SURFACE, 0);
            }
        }
        for (int y = 0; y < gateH; y++) for (int x = (int) -gate - 1; x <= gate + 1; x++) for (int z = (int) -gate - 1; z <= gate + 1; z++)
            if (inBounds(x, y, z) && Math.hypot(x, z) < gate - Math.max(0, y - gateH + 4) * .9) grid[index(x, y, z)] = EMPTY;
    }

    private void caps(Piece p) {
        String arm = w(p, "arm", "bezier");
        int armFrom = (int) v(p, "arm-from", height * .44);
        double ar0 = v(p, "arm-r0", 7), ar1 = v(p, "arm-r1", 3.2), sink = v(p, "sink", 0), baseOff = v(p, "base-offset", 5);
        double vd = v(p, "vines-down", 0), vu = v(p, "vines-up", 0), lights = v(p, "lights", 0), holes = v(p, "holes", .05), edge = v(p, "edge", .30);
        List<Piece> list = entries(p);
        for (int k = 0; k < list.size(); k++) {
            Piece e = list.get(k);
            double a = ph + rad(v(e, "angle", 0)) + (random.nextDouble() - .5) * .4, rc = v(e, "radius", radius * .3);
            double cy = v(e, "height", height * .7) - (sink > 0 ? rc * sink + 4 : 0), off = v(e, "offset", 0);
            double dome = v(e, "dome", .2) * rc, thick = v(e, "thickness", 5), droop = v(e, "droop", 0), curl = v(e, "curl", 0), tilt = v(e, "tilt", 0);
            double tx, tz;
            switch (arm) {
                case "stem" -> {
                    int base = spineTop;
                    tx = Math.cos(a) * off; tz = Math.sin(a) * off;
                    stem(spineX[base] + Math.cos(a) * baseOff, spineZ[base] + Math.sin(a) * baseOff, base - 4, (int) cy - 2, tx, tz,
                            ar0, ar1, 0, 6, 1.0, 3, .05, .1, 1.2, .2, false, false, 70 + k);
                }
                case "bezier" -> {
                    int ys = Math.max(spineBottom + 4, Math.min(spineTop, armFrom - 6 + 3 * k));
                    tx = spineX[ys] + Math.cos(a) * off; tz = spineZ[ys] + Math.sin(a) * off;
                    double[] p0 = {spineX[ys], ys, spineZ[ys]}, p1 = {spineX[ys] + Math.cos(a) * off * .5, ys + (cy - ys) * .35, spineZ[ys] + Math.sin(a) * off * .5};
                    double[] p2 = {tx, cy - (cy - ys) * .35, tz}, p3 = {tx, cy - 1, tz};
                    bezierTube(p0, p1, p2, p3, Math.max(ar1, ar0 - 1.2 * k), ar1, LOG);
                }
                default -> { tx = Math.cos(a) * off; tz = Math.sin(a) * off; }
            }
            capG(tx, cy, tz, rc, dome, thick, droop, curl, a, tilt, vd, vu, lights, LEAF, holes, edge);
        }
    }

    private void spiralShelves(Piece p) {
        int caps = n(p, "count", 11);
        double step = rad(v(p, "step", 60)), from = v(p, "from", height * .18), to = v(p, "to", height * .84);
        double size = v(p, "size", 12), swell = v(p, "size-swell", 26), off = v(p, "offset", .62), tilt = v(p, "tilt", .10), curl = v(p, "curl", .08);
        double dome = v(p, "dome", .06), thick = v(p, "thickness", 3), vu = v(p, "vines-up", .05), lights = v(p, "lights", .03), holes = v(p, "holes", .05);
        for (int k = 0; k < caps; k++) {
            double u = k / (double) Math.max(1, caps - 1), a = ph + k * step + (random.nextDouble() - .5) * .25;
            int y = spineY(from + (to - from) * u);
            double rc = (size + swell * Math.sin(Math.PI * Math.min(1, u * 1.15)) + 4 * random.nextDouble()) * scale;
            double o = spineR[y] + rc * off;
            double cx = spineX[y] + Math.cos(a) * o, cz = spineZ[y] + Math.sin(a) * o;
            tube(spineX[y], y - 2, spineZ[y], 3.0, cx * .5 + spineX[y] * .5, y - 1, cz * .5 + spineZ[y] * .5, 2.0, LOG, 0);
            capG(cx, y, cz, rc, rc * dome, thick, 0, curl, a, tilt, 0, vu, lights, LEAF, holes, .30);
        }
        if (p.has("top-radius")) {
            int ys = spineTop;
            capG(spineX[ys], v(p, "top-height", height * .90), spineZ[ys], v(p, "top-radius"), v(p, "top-dome", 4), v(p, "top-thickness", 5), 0, .10,
                    ph + 2, v(p, "top-tilt", .22), 0, vu * 1.4, lights * 1.3, LEAF, holes * .8, .30);
        }
    }

    private void tiers(Piece p) {
        int top = spineTop;
        double droop = v(p, "droop", .10);
        double neckFrom = v(p, "neck-from", height * .62), nr0 = v(p, "neck-r0", 6), nr1 = v(p, "neck-r1", 5);
        for (Piece e : entries(p)) {
            double rc = v(e, "radius", radius * .5), cy = v(e, "height", height * .7);
            capG(spineX[top], cy, spineZ[top], rc, rc * v(e, "dome", .3), v(e, "thickness", 5), droop, 0, 0, 0, 0, 0, 0, LEAF, 0, .30);
            if (cy > top + 2) tube(spineX[top], neckFrom, spineZ[top], nr0, spineX[top], cy, spineZ[top], nr1, LOG, 0);
        }
    }

    /**
     * General cap or plate: dome above 0 rises, below 0 makes a bowl; droop lets the rim hang beyond 60 % of the radius,
     * curl lifts it beyond 72 %; tilt is the rise per block along angle {@code ta}; vines down/up and lights in the
     * underside by chance; {@code edge} is the raggedness of the outline.
     */
    void capG(double cx, double cy, double cz, double rc, double dome, double thick, double droop, double curl, double ta, double tilt,
              double vDown, double vUp, double lights, byte mat, double holes, double edge) {
        double sl = cx * .37 + cz * .11;
        for (int x = (int) Math.floor(cx - rc * 1.25); x <= cx + rc * 1.25; x++)
            for (int z = (int) Math.floor(cz - rc * 1.25); z <= cz + rc * 1.25; z++) {
                double dx = x - cx, dz = z - cz, d = Math.hypot(dx, dz), ang = Math.atan2(dz, dx);
                double e = rc * (1 + edge * (noise(Math.cos(ang) * 2 + sl, Math.sin(ang) * 2, 0, 95) - .5));
                if (d > e) continue;
                double u = d / e, topY = cy + dome * (1 - u * u) + tilt * (dx * Math.cos(ta) + dz * Math.sin(ta));
                double th = thick * (1 - .3 * u);
                if (droop > 0 && u > .6) th += Math.pow((u - .6) / .4, 1.6) * rc * droop;
                if (curl > 0 && u > .72) topY += Math.pow((u - .72) / .28, 1.5) * rc * curl;
                int yTop = (int) Math.round(topY), yBot = (int) Math.round(topY - th);
                if (yTop >= height - 1) { clippedTop += yTop - (height - 2); yTop = height - 2; }
                for (int y = Math.max(1, yBot); y <= yTop; y++) if (hash(x, y, z, 96) >= holes) put(x, y, z, mat);
                if (!inBounds(x, yBot, z) || yBot < 2) continue;
                if (hash(x, yBot, z, 97) < lights && grid[index(x, yBot, z)] == mat) grid[index(x, yBot, z)] = LIGHT;
                if (hash(x, yBot, z, 98) < vDown) {
                    int len = 6 + (int) (hash(x, yBot, z, 99) * 34 * (.4 + u) * Math.max(.4, hs / 1.6));
                    for (int k = 1; k <= len; k++) { int y = yBot - k; if (y < 1 || !inBounds(x, y, z) || grid[index(x, y, z)] != EMPTY) break; grid[index(x, y, z)] = VINE; }
                }
                if (hash(x, yTop, z, 100) < vUp) {
                    int len = 4 + (int) (hash(x, yTop, z, 101) * 18);
                    for (int k = 1; k <= len; k++) { int y = yTop + k; if (y >= height - 1 || !inBounds(x, y, z) || grid[index(x, y, z)] != EMPTY) break; grid[index(x, y, z)] = UPVINE; }
                }
            }
    }

    // ------------------------------------------------------------------ measures
    private void measureRoots() {
        rootsMeasured = true;
        double bx = spineX[Math.max(0, spineBottom)], bz = spineZ[Math.max(0, spineBottom)], m = 0;
        for (int y = 0; y <= 10 && y < height; y++) for (int x = -extent; x < extent; x++) for (int z = -extent; z < extent; z++)
            if (wood(grid[index(x, y, z)])) m = Math.max(m, Math.hypot(x - bx, z - bz));
        // arch roots (mangrove) stand higher: every root block counts
        for (int y = 11; y < height; y++) for (int x = -extent; x < extent; x++) for (int z = -extent; z < extent; z++)
            if (grid[index(x, y, z)] == ROOT) m = Math.max(m, Math.hypot(x - bx, z - bz));
        rootReach = m;
    }

    private void measureCrown() {
        double m = 0;
        for (int y = 0; y < height; y++) for (int x = -extent; x < extent; x++) for (int z = -extent; z < extent; z++)
            if (leaves(grid[index(x, y, z)])) m = Math.max(m, Math.hypot(x, z));
        crownRadius = m;
    }

    /** Wood not joined to the trunk (corner or edge contact counts) is removed; the fallen limb lies apart on purpose. */
    private void removeLooseWood() {
        int y0 = 0;
        int start = -1;
        for (int y = y0; y < Math.min(height, 8) && start < 0; y++) if (wood(at(0, y, 0))) start = index(0, y, 0);
        if (start < 0) for (int y = 0; y < height && start < 0; y++)
            for (int x = -16; x <= 16 && start < 0; x++) for (int z = -16; z <= 16 && start < 0; z++) if (wood(at(x, y, z))) start = index(x, y, z);
        if (start < 0) return;
        java.util.BitSet seen = new java.util.BitSet(grid.length);
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        queue.add(start); seen.set(start);
        int plane = size * size;
        while (!queue.isEmpty()) {
            int i = queue.poll();
            int yy = i / plane - depth, rem = i % plane, x = rem / size - extent, z = rem % size - extent;
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                int ax = x + dx, ay = yy + dy, az = z + dz;
                if (!inBounds(ax, ay, az)) continue;
                int j = index(ax, ay, az);
                if (seen.get(j) || !(wood(grid[j]) || decoration(grid[j]))) continue;
                seen.set(j); queue.add(j);
            }
        }
        for (int i = 0; i < grid.length; i++) if ((wood(grid[i]) || decoration(grid[i])) && !seen.get(i)) grid[i] = EMPTY;
    }
}
