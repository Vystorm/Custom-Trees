package at.esoren.customtrees;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * The runes burned into a master tree's trunk (1.53.0), in the approved "scorch gradient" look: froglight strokes,
 * terracotta close around them, then basalt and blackstone scattered into the bark, no rectangle. Optional rings
 * (rough burnt bands) above and below, optional veins (style "seams") rising from the roots into the strokes.
 *
 * <p>The 24 Elder Futhark glyphs are our own drawings on a 7 x 11 grid (the proposal's runes.md), kept here as straight
 * bitmaps; each glyph also has stroke polylines from which a slightly wobbled version is drawn per tree. When the
 * wobble changes a glyph's shape (other number of strokes or holes, or a filled 2 x 2 blob the straight glyph does not
 * have, as jera did) the next seed is tried and finally the straight bitmap is used.
 */
final class MasterRunes {
    static final List<String> NAMES = List.of("fehu", "uruz", "thurisaz", "ansuz", "raidho", "kaunan", "gebo", "wunjo", "hagalaz",
            "naudiz", "isaz", "jera", "eihwaz", "perthro", "algiz", "sowilo", "tiwaz", "berkano", "ehwaz", "mannaz", "laguz", "ingwaz",
            "dagaz", "othala");
    /** Straight glyphs, 7 wide x 11 high, rows top to bottom ('#' = stroke). */
    private static final String[] BITMAPS = {
            "#..#...|#.##...|###..#.|##..##.|#..##..|#.##...|###....|##.....|#......|#......|#......", // fehu
            "#......|###....|#.##...|#..##..|#...##.|#....#.|#....#.|#....#.|#....#.|#....#.|#....#.", // uruz
            ".#.....|.#.....|.#.....|.##....|.###...|.#.##..|.#.##..|.###...|.##....|.#.....|.#.....", // thurisaz
            ".#.....|.##....|.###...|.#.##..|.#..##.|.##....|.###...|.#.##..|.#..##.|.#.....|.#.....", // ansuz
            ".#.....|.##....|.###...|.#.##..|.#.##..|.###...|.##....|.##....|.###...|.#.##..|.#..##.", // raidho
            ".......|.....#.|....##.|...##..|..##...|.##....|.##....|..##...|...##..|....##.|.......", // kaunan
            ".......|.......|#.....#|##...##|.##.##.|..###..|..###..|.##.##.|##...##|.......|.......", // gebo
            ".#.....|.##....|.###...|.#.##..|.#.##..|.###...|.##....|.#.....|.#.....|.#.....|.#.....", // wunjo
            "#....#.|#....#.|#....#.|#....#.|###..#.|#.##.#.|#..###.|#...##.|#....#.|#....#.|#....#.", // hagalaz
            "...#...|...#...|...#...|.#.#...|.###...|..##...|...##..|...###.|...#...|...#...|...#...", // naudiz
            "...#...|...#...|...#...|...#...|...#...|...#...|...#...|...#...|...#...|...#...|...#...", // isaz
            ".......|..#....|.##....|##.....|##.....|.##.#..|....##.|.....##|.....##|....##.|.......", // jera
            "...#...|...##..|...###.|...#.##|...#...|...#...|...#...|#..#...|##.#...|.###...|..##...", // eihwaz
            "#......|##...#.|###.##.|#.###..|#......|#......|#......|#..#...|#.###..|###.##.|##.....", // perthro
            "...#...|#..#..#|##.#.##|.#####.|..###..|...#...|...#...|...#...|...#...|...#...|...#...", // algiz
            "....#..|...##..|..##...|.##....|.##....|..##...|...##..|....##.|....##.|...##..|..##...", // sowilo
            "...#...|..###..|.#####.|##.#.##|...#...|...#...|...#...|...#...|...#...|...#...|...#...", // tiwaz
            ".#.....|.##....|.####..|.#.##..|.###...|.##....|.##....|.####..|.#.##..|.###...|.##....", // berkano
            "#.....#|##...##|###.###|#.###.#|#.....#|#.....#|#.....#|#.....#|#.....#|#.....#|#.....#", // ehwaz
            "#.....#|##...##|###.###|#.###.#|#.###.#|###.###|##...##|#.....#|#.....#|#.....#|#.....#", // mannaz
            ".#.....|.##....|.###...|.#.##..|.#..##.|.#.....|.#.....|.#.....|.#.....|.#.....|.#.....", // laguz
            ".......|.......|...#...|..###..|.##.##.|##...##|##...##|.##.##.|..###..|.......|.......", // ingwaz
            "#.....#|##...##|##...##|###.###|#.#.#.#|#.###.#|#.###.#|#.#.#.#|###.###|##...##|##...##", // dagaz
            "...#...|..###..|.##.##.|##...##|##...##|.##.##.|..###..|..###..|.##.##.|##...##|#.....#", // othala
    };
    /** Stroke polylines (x, y pairs on the 7 x 11 grid) of the same glyphs, for the wobbled drawing. */
    private static final double[][][] STROKES = {
            {{0, 0, 0, 10}, {0, 3, 3, 0}, {0, 7, 5, 2}},                                  // fehu
            {{0, 10, 0, 0, 5, 4, 5, 10}},                                                 // uruz
            {{1, 0, 1, 10}, {1, 3, 3, 5, 1, 8}},                                          // thurisaz
            {{1, 0, 1, 10}, {1, 0, 5, 4}, {1, 5, 5, 9}},                                  // ansuz
            {{1, 0, 1, 10}, {1, 0, 3, 3, 1, 6, 5, 10}},                                   // raidho
            {{5, 1, 1, 5, 5, 9}},                                                         // kaunan
            {{0, 2, 6, 8}, {6, 2, 0, 8}},                                                 // gebo
            {{1, 0, 1, 10}, {1, 0, 3, 3, 1, 6}},                                          // wunjo
            {{0, 0, 0, 10}, {5, 0, 5, 10}, {0, 4, 5, 8}},                                 // hagalaz
            {{3, 0, 3, 10}, {1, 3, 5, 7}},                                                // naudiz
            {{3, 0, 3, 10}},                                                              // isaz
            {{2, 1, 0, 3, 2, 5}, {4, 5, 6, 7, 4, 9}},                                     // jera
            {{3, 0, 3, 10}, {3, 0, 6, 3}, {3, 10, 0, 7}},                                 // eihwaz
            {{0, 0, 0, 10}, {0, 0, 3, 3, 5, 1}, {0, 10, 3, 7, 5, 9}},                     // perthro
            {{3, 0, 3, 10}, {3, 4, 0, 1}, {3, 4, 6, 1}},                                  // algiz
            {{4, 0, 1, 3, 5, 7, 2, 10}},                                                  // sowilo
            {{3, 0, 3, 10}, {3, 0, 0, 3}, {3, 0, 6, 3}},                                  // tiwaz
            {{1, 0, 1, 10}, {1, 0, 4, 2.5, 1, 5, 4, 7.5, 1, 10}},                         // berkano
            {{0, 0, 0, 10}, {6, 0, 6, 10}, {0, 0, 3, 3, 6, 0}},                           // ehwaz
            {{0, 0, 0, 10}, {6, 0, 6, 10}, {0, 0, 6, 6}, {6, 0, 0, 6}},                   // mannaz
            {{1, 0, 1, 10}, {1, 0, 5, 4}},                                                // laguz
            {{3, 2, 6, 5, 3, 8, 0, 5, 3, 2}},                                             // ingwaz
            {{0, 0, 0, 10}, {6, 0, 6, 10}, {0, 0, 6, 10}, {6, 0, 0, 10}},                 // dagaz
            {{0, 3, 3, 0, 6, 3}, {0, 3, 6, 9}, {6, 3, 0, 9}, {0, 9, 0, 10}, {6, 9, 6, 10}} // othala
    };
    static final double WOBBLE = .35;
    static final int GLYPH_W = 7, GLYPH_H = 11;

    enum RingStyle { ROUGH, PLAIN, ZIGZAG;
        String id() { return name().toLowerCase(Locale.ROOT); }
        static RingStyle of(String id) {
            for (RingStyle s : values()) if (s.id().equalsIgnoreCase(id)) return s;
            return null;
        }
    }

    private MasterRunes() {}

    static int index(String name) { return name == null ? -1 : NAMES.indexOf(name.toLowerCase(Locale.ROOT)); }

    /** The straight glyph, [row][col], row 0 at the top. */
    static boolean[][] straight(String rune) {
        String[] rows = BITMAPS[index(rune)].split("\\|");
        boolean[][] g = new boolean[GLYPH_H][GLYPH_W];
        for (int r = 0; r < GLYPH_H; r++) for (int c = 0; c < GLYPH_W; c++) g[r][c] = rows[r].charAt(c) == '#';
        return g;
    }

    /** A glyph drawn from its strokes with a seeded wobble (0 = straight strokes), on the 7 x 11 grid. */
    static boolean[][] wobbled(String rune, double wobble, long seed) {
        Random rnd = new Random(seed ^ rune.hashCode() * 0x9E3779B97F4A7C15L);
        boolean[][] m = new boolean[GLYPH_H][GLYPH_W];
        for (double[] poly : STROKES[index(rune)]) {
            List<double[]> pts = new ArrayList<>();
            java.util.Map<Long, double[]> jit = new java.util.HashMap<>();
            for (int i = 0; i < poly.length; i += 2) {
                long key = Double.doubleToLongBits(poly[i]) * 31 + Double.doubleToLongBits(poly[i + 1]);
                final int at = i;
                double[] p = jit.computeIfAbsent(key, k -> new double[]{poly[at] + (rnd.nextDouble() * 2 - 1) * wobble * .6,
                        poly[at + 1] + (rnd.nextDouble() * 2 - 1) * wobble * .6});
                if (!pts.isEmpty()) {
                    double[] a = pts.getLast();
                    pts.add(new double[]{(a[0] + p[0]) / 2 + (rnd.nextDouble() * 2 - 1) * wobble, (a[1] + p[1]) / 2 + (rnd.nextDouble() * 2 - 1) * wobble * .5});
                }
                pts.add(p);
            }
            for (int s = 0; s + 1 < pts.size(); s++) {
                double ax = pts.get(s)[0], ay = pts.get(s)[1], bx = pts.get(s + 1)[0], by = pts.get(s + 1)[1];
                boolean[][] seg = new boolean[GLYPH_H][GLYPH_W];
                for (int y = 0; y < GLYPH_H; y++) for (int x = 0; x < GLYPH_W; x++) if (dist(x, y, ax, ay, bx, by) <= .5 + 1e-9) seg[y][x] = true;
                // single-step stairs: a diagonal step adds one block, so the stroke stays joined along block edges
                for (int y = 0; y + 1 < GLYPH_H; y++) for (int x = 0; x < GLYPH_W; x++) {
                    if (!seg[y][x]) continue;
                    for (int dx = -1; dx <= 1; dx += 2) {
                        int x2 = x + dx;
                        if (x2 < 0 || x2 >= GLYPH_W || !seg[y + 1][x2] || seg[y][x2] || seg[y + 1][x]) continue;
                        seg[y + 1][x] = true;
                    }
                }
                for (int y = 0; y < GLYPH_H; y++) for (int x = 0; x < GLYPH_W; x++) if (seg[y][x]) m[y][x] = true;
            }
        }
        return m;
    }

    private static double dist(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay, l = dx * dx + dy * dy;
        double t = l == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / l));
        return Math.hypot(ax + t * dx - px, ay + t * dy - py);
    }

    /** Stroke pieces (8-connected), holes (closed background areas) and filled 2 x 2 blobs of a glyph. */
    static int[] shape(boolean[][] g) {
        int h = g.length, w = g[0].length;
        int strokes = regions(g, true, true, false);
        // background with a one-cell frame: every region but the outer one is a hole
        boolean[][] bg = new boolean[h + 2][w + 2];
        for (int y = 0; y < h + 2; y++) for (int x = 0; x < w + 2; x++) bg[y][x] = y == 0 || x == 0 || y == h + 1 || x == w + 1 || !g[y - 1][x - 1];
        int holes = regions(bg, true, false, false) - 1;
        int blobs = 0;
        for (int y = 0; y + 1 < h; y++) for (int x = 0; x + 1 < w; x++) if (g[y][x] && g[y + 1][x] && g[y][x + 1] && g[y + 1][x + 1]) blobs++;
        return new int[]{strokes, holes, blobs};
    }

    private static int regions(boolean[][] g, boolean value, boolean diagonal, boolean unused) {
        int h = g.length, w = g[0].length, count = 0;
        boolean[][] seen = new boolean[h][w];
        int[] stack = new int[h * w * 2];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if (seen[y][x] || g[y][x] != value) continue;
            count++;
            int sp = 0; stack[sp++] = y; stack[sp++] = x; seen[y][x] = true;
            while (sp > 0) {
                int cx = stack[--sp], cy = stack[--sp];
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dy == 0 || !diagonal && dx != 0 && dy != 0) continue;
                    int ny = cy + dy, nx = cx + dx;
                    if (ny < 0 || nx < 0 || ny >= h || nx >= w || seen[ny][nx] || g[ny][nx] != value) continue;
                    seen[ny][nx] = true; stack[sp++] = ny; stack[sp++] = nx;
                }
            }
        }
        return count;
    }

    /** Whether the wobbled glyph keeps the straight glyph's shape. */
    static boolean keepsShape(boolean[][] wobbled, boolean[][] straight) {
        int[] a = shape(wobbled), b = shape(straight);
        return a[0] == b[0] && a[1] == b[1] && a[2] <= b[2];
    }

    /** The glyph a tree gets: wobbled for its seed if the shape holds (three seeds tried), else the straight bitmap. */
    static boolean[][] glyph(String rune, long seed) {
        boolean[][] straight = straight(rune);
        for (int attempt = 0; attempt < 3; attempt++) {
            boolean[][] w = wobbled(rune, WOBBLE, seed + attempt * 0x632BE59BD9B4E019L);
            if (keepsShape(w, straight)) return w;
        }
        return straight;
    }

    // ------------------------------------------------------------------ burning into the trunk
    /** The choices of one tree: runes (1..4, one per cardinal face from {@code facing} on, turning right), rings, veins. */
    record Burn(List<String> runes, boolean rings, RingStyle ringStyle, boolean veins, double facing) {}

    /** Burns runes, rings and veins into the grid; returns how many blocks changed. Only planned wood is replaced. */
    static int burn(MasterShape t, Burn burn, Random random) {
        int changed = 0;
        if (burn.runes().isEmpty()) return 0;
        int bottom = Math.max(1, t.runeBottom);
        int mid = Math.min(t.spineTop, bottom + GLYPH_H / 2);
        double cx = t.spineX[Math.max(0, mid)], cz = t.spineZ[Math.max(0, mid)], cr = t.spineR[Math.max(0, mid)];
        for (int k = 0; k < burn.runes().size() && k < 4; k++) {
            double a = burn.facing() + k * Math.PI / 2;
            int nx = (int) Math.round(Math.cos(a)), nz = (int) Math.round(Math.sin(a));
            boolean[][] g = glyph(burn.runes().get(k), t.seed + k * 7919L);
            changed += panel(t, g, bottom, cx, cz, cr, nx, nz, burn.veins(), random);
        }
        if (burn.rings()) {
            changed += ring(t, bottom - 2, -1, burn.ringStyle(), random);
            changed += ring(t, bottom + GLYPH_H + 1, 1, burn.ringStyle(), random);
        }
        return changed;
    }

    /** One rune on the face with outward normal (nx, nz): scorch gradient, then veins into its feet. */
    private static int panel(MasterShape t, boolean[][] g, int bottom, double cx, double cz, double cr, int nx, int nz, boolean veins, Random random) {
        int gh = g.length, gw = g[0].length, changed = 0;
        int rx = nz, rz = -nx; // the viewer's right when looking at this face
        List<int[]> feet = new ArrayList<>();
        flatten(t, gh, gw, bottom, cx, cz, cr, nx, nz, rx, rz);
        for (int row = -4; row < gh + 4; row++) for (int col = -4; col < gw + 4; col++) {
            boolean stroke = row >= 0 && col >= 0 && row < gh && col < gw && g[row][col];
            double d = 99;
            if (!stroke) for (int r = 0; r < gh; r++) for (int c = 0; c < gw; c++) if (g[r][c]) d = Math.min(d, Math.hypot(r - row, c - col));
            double u = t.hash(col, row, nx * 3 + nz, 150);
            byte m = stroke ? MasterGrid.FROG : d <= 1.5 && u < .95 ? MasterGrid.TERRA : d <= 2.3 && u < .65 ? (u < .5 ? MasterGrid.CHAR1 : MasterGrid.CHAR2)
                    : d <= 3.3 && u < .2 ? MasterGrid.CHAR1 : MasterGrid.EMPTY;
            if (m == MasterGrid.EMPTY) continue;
            double lateral = col - (gw - 1) / 2.0;
            int y = bottom + (gh - 1 - row);
            int[] p = surface(t, cx + rx * lateral, cz + rz * lateral, y, nx, nz, cr + 6);
            if (p == null) continue;
            t.set(p[0], p[1], p[2], m); changed++;
            clearInFront(t, p, nx, nz);
            if (stroke && row >= gh * .55 && (row + 1 >= gh || !g[row + 1][col])) feet.add(new int[]{p[0], p[1], p[2], (int) Math.round(lateral * 2)});
        }
        if (veins && !feet.isEmpty()) changed += veins(t, feet, cx, cz, cr, nx, nz, rx, rz, random);
        return changed;
    }

    /**
     * Fills the deep bark flutes under a rune panel with bark, so the panel lies on one face of the trunk within a
     * block or two (a fluted trunk would otherwise swallow strokes in its grooves, hidden from the side).
     */
    private static void flatten(MasterShape t, int gh, int gw, int bottom, double cx, double cz, double cr, int nx, int nz, int rx, int rz) {
        List<int[]> cells = new ArrayList<>();
        List<Integer> depths = new ArrayList<>();
        for (int row = -3; row < gh + 3; row++) for (int col = -3; col < gw + 3; col++) {
            double lateral = col - (gw - 1) / 2.0;
            int y = bottom + (gh - 1 - row);
            int[] p = surface(t, cx + rx * lateral, cz + rz * lateral, y, nx, nz, cr + 6);
            if (p == null) continue;
            int depth = (int) Math.round((p[0] - cx) * nx + (p[2] - cz) * nz);
            cells.add(p); depths.add(depth);
        }
        if (cells.isEmpty()) return;
        List<Integer> sorted = new ArrayList<>(depths);
        sorted.sort(null);
        int target = sorted.get((int) (sorted.size() * .75)) - 1;
        for (int i = 0; i < cells.size(); i++) {
            int[] p = cells.get(i);
            for (int s = 1; depths.get(i) + s <= target; s++) {
                int x = p[0] + nx * s, z = p[2] + nz * s;
                byte b = t.at(x, p[1], z);
                if (b != MasterGrid.EMPTY && !MasterGrid.leafy(b) && b != MasterGrid.CARPET) break;
                t.set(x, p[1], z, MasterGrid.BARK);
            }
        }
    }

    /** First trunk block met when marching from {@code reach} outside the axis inward along the face normal. */
    private static int[] surface(MasterShape t, double px, double pz, int y, int nx, int nz, double reach) {
        if (y < 0 || y >= t.height) return null;
        for (double s = reach; s > -reach; s -= 1) {
            int x = (int) Math.round(px + nx * s), z = (int) Math.round(pz + nz * s);
            byte b = t.at(x, y, z);
            if (MasterGrid.wood(b) || MasterGrid.decoration(b)) return new int[]{x, y, z};
        }
        return null;
    }

    /** Leaves, moss or vines directly in front of a burnt block would hide it. */
    private static void clearInFront(MasterShape t, int[] p, int nx, int nz) {
        for (int s = 1; s <= 3; s++) {
            int x = p[0] + nx * s, z = p[2] + nz * s;
            byte b = t.at(x, p[1], z);
            if (MasterGrid.leafy(b) || b == MasterGrid.CARPET) t.set(x, p[1], z, MasterGrid.EMPTY);
        }
    }

    /** Style "seams": three veins from the ground in front of the face up into the outer and middle stroke feet. */
    private static int veins(MasterShape t, List<int[]> feet, double cx, double cz, double cr, int nx, int nz, int rx, int rz, Random random) {
        feet.sort(Comparator.comparingInt(f -> f[3]));
        int[][] ends = {feet.getFirst(), feet.get(feet.size() / 2), feet.getLast()};
        double[] starts = {-16, 3, 19};
        int changed = 0;
        for (int k = 0; k < 3; k++) {
            int[] f = ends[k];
            double lat0 = starts[k], latF = f[3] / 2.0, drift = 0;
            List<int[]> path = new ArrayList<>();
            for (double y = 1; y < f[1]; y += .25) {
                double tt = (y - 1) / Math.max(1, f[1] - 1), s = tt * tt * (3 - 2 * tt);
                drift = (drift + (random.nextDouble() - .5) * .6) * .9;
                double lat = lat0 + (latF - lat0) * s + drift * (1 - tt);
                int[] p = surface(t, cx + rx * lat, cz + rz * lat, (int) Math.round(y), nx, nz, cr + 30);
                if (p != null && (path.isEmpty() || !Arrays.equals(path.getLast(), p))) path.add(p);
            }
            for (int i = 0; i < path.size(); i++) {
                double fr = i / (double) Math.max(1, path.size() - 1);
                int[] p = path.get(i);
                byte core = fr > .3 ? MasterGrid.FROG : fr > .15 ? MasterGrid.TERRA : MasterGrid.CHAR1;
                if (t.at(p[0], p[1], p[2]) != MasterGrid.FROG) { t.set(p[0], p[1], p[2], core); changed++; }
                clearInFront(t, p, nx, nz);
                // the seam: terracotta beside the glowing core
                for (int side = -1; side <= 1; side += 2) {
                    int[] q = surface(t, p[0] + rx * side - nx * 0.0, p[2] + rz * side, p[1], nx, nz, cr + 30);
                    if (q == null || !MasterGrid.wood(t.at(q[0], q[1], q[2]))) continue;
                    t.set(q[0], q[1], q[2], fr > .3 ? MasterGrid.TERRA : MasterGrid.CHAR1); changed++;
                }
            }
            if (path.size() > 12) {                            // one short fork fading out
                int[] p = path.get(path.size() / 3 + random.nextInt(Math.max(1, path.size() / 2)));
                int side = random.nextBoolean() ? 1 : -1, len = 8 + random.nextInt(7);
                for (int s = 1; s <= len; s++) {
                    int[] q = surface(t, p[0] + rx * side * s, p[2] + rz * side * s, p[1] + s / 2, nx, nz, cr + 30);
                    if (q == null || !MasterGrid.wood(t.at(q[0], q[1], q[2]))) continue;
                    t.set(q[0], q[1], q[2], s < len * .5 ? MasterGrid.FROG : s < len * .8 ? MasterGrid.TERRA : MasterGrid.CHAR1); changed++;
                }
            }
        }
        return changed;
    }

    /**
     * A ring around the whole trunk at row {@code y} (and the rows away from the panel, {@code dir} -1 below, +1 above).
     * Rough: two rows of terracotta and basalt with ragged rows beside them and ember froglights; plain: terracotta,
     * froglight, terracotta; zigzag: three terracotta rows with a froglight zigzag.
     */
    private static int ring(MasterShape t, int y, int dir, RingStyle style, Random random) {
        int changed = 0;
        int rows = style == RingStyle.ROUGH ? 4 : 3;
        for (int k = 0; k < rows; k++) {
            int yy = y + dir * k;
            if (yy < 1 || yy >= t.height || yy > t.spineTop) continue;
            double cx = t.spineX[yy], cz = t.spineZ[yy], cr = t.spineR[yy] * 1.25 + 4;
            int steps = (int) Math.ceil(cr * Math.PI * 4);
            int[] last = null;
            for (int s = 0; s < steps; s++) {
                double a = s * Math.PI * 2 / steps;
                int[] p = outermost(t, cx, cz, yy, a, cr);
                if (p == null || Arrays.equals(p, last)) continue;
                last = p;
                byte cur = t.at(p[0], p[1], p[2]);
                if (!MasterGrid.wood(cur)) continue;
                int arc = (int) Math.round(a * t.spineR[yy]);
                double u = t.hash(p[0], yy, p[2], 151);
                byte m = switch (style) {
                    case PLAIN -> k == 1 ? MasterGrid.FROG : MasterGrid.TERRA;
                    case ZIGZAG -> new int[]{0, 1, 2, 1}[Math.floorMod(arc, 4)] == k ? MasterGrid.FROG : MasterGrid.TERRA;
                    case ROUGH -> {
                        // rows 1 and 2 are the band, 0 (next to the panel) and 3 (away) are ragged
                        boolean core = k == 1 || k == 2;
                        if (core) yield u < .06 ? MasterGrid.FROG : u < .72 ? MasterGrid.TERRA : u < .9 ? MasterGrid.CHAR1 : MasterGrid.CHAR2;
                        yield u < .12 ? MasterGrid.TERRA : u < .38 ? MasterGrid.CHAR1 : u < .45 ? MasterGrid.CHAR2 : MasterGrid.EMPTY;
                    }
                };
                if (m == MasterGrid.EMPTY) continue;
                t.set(p[0], p[1], p[2], m); changed++;
                clearInFront(t, p, (int) Math.signum(Math.round(Math.cos(a))), (int) Math.signum(Math.round(Math.sin(a))));
            }
        }
        return changed;
    }

    /** Outermost trunk block along angle {@code a} at height y, marching inward from {@code reach}. */
    private static int[] outermost(MasterShape t, double cx, double cz, int y, double a, double reach) {
        for (double s = reach; s > 0; s -= .5) {
            int x = (int) Math.round(cx + Math.cos(a) * s), z = (int) Math.round(cz + Math.sin(a) * s);
            byte b = t.at(x, y, z);
            if (MasterGrid.wood(b) || MasterGrid.decoration(b)) return new int[]{x, y, z};
        }
        return null;
    }
}
