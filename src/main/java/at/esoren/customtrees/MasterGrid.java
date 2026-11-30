package at.esoren.customtrees;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Voxel grid and drawing primitives of the master trees (1.53.0): trunk slices with flutes and twist, buttress and arch
 * roots, underground sinkers, space colonisation with the pipe model, leaf pads with crown shyness, conifer branches,
 * curtains, moss and caps. The primitives are the world-tree recipe ({@link ScaledWorldTree}, Core's GiantTree) at full
 * detail scale, developed further for trees that reach from the ground to the build height. The grid is centred on
 * the trunk axis of a 25x25 square (axis on a block centre); {@code y = 0} is the planting level, wood may reach
 * {@link #depth} blocks below it. Pure and deterministic: no world access, every random draw comes from the seed.
 */
class MasterGrid {
    static final byte EMPTY = 0, LOG = 1, BARK = 2, ROOT = 3, LEAF = 4, VINE = 5, HANG = 6, CARPET = 7, LEAF2 = 8, LEAF3 = 9,
            SNOW = 10, FROG = 11, TERRA = 12, CHAR1 = 13, CHAR2 = 14, LIGHT = 15, NEST = 16, HEART = 17, UPVINE = 18,
            PETAL = 19, GLOWV = 20, COCOA = 21, SPOT = 22, MOSSB = 23, RDIRT = 24, HROOT = 25, FALLEN = 26, PROPAGULE = 27;
    /** Number of palette slots (block kinds a master tree can use). */
    static final int KINDS = 28;
    static final int SURFACE = 0, FIN = 1, ARCH = 2;
    static final double TAU = Math.PI * 2;

    interface Envelope { boolean inside(double x, double y, double z); }

    final long seed;
    final int height, radius, extent, depth, size;
    /** Crown scale of this tree against its recipe (height below 255 or a crown cap shrink it); 1 = recipe size. */
    final double scale;
    final double hs, rs;
    final byte[] grid, owner;
    final Random random, under;
    /** Root ground contacts (x, z, angle, radius) and root ends, for the underground pass. */
    final List<double[]> touches = new ArrayList<>(), ends = new ArrayList<>();
    private boolean belowOnly;
    /** Blocks rejected by the grid bounds: horizontally ({@code clipped}) and at the top ({@code clippedTop}). */
    int clipped, clippedTop;
    /** Leaves removed to fit the block limit (see MasterPlan.thin). */
    int thinned;
    double leafHoles = .08;
    double[] spineX, spineZ, spineR;
    int spineBottom, spineTop = -1;

    // Branch skeleton (space colonisation + pipe model).
    double[] nx = new double[4096], ny = new double[4096], nz = new double[4096], nt = new double[4096], nr = new double[4096];
    int[] npar = new int[4096], nlimb = new int[4096], nchild = new int[4096];
    boolean[] nseed = new boolean[4096], nhidden = new boolean[4096];
    int nodes;

    MasterGrid(long seed, int height, int radius, double scale, int extent, int depth) {
        this.seed = seed; this.height = height; this.radius = radius; this.scale = scale; this.extent = extent; this.depth = depth;
        size = extent * 2;
        long cells = (long) size * size * (height + depth);
        if (cells > 160_000_000L) throw new IllegalArgumentException("master tree grid too large: " + cells);
        grid = new byte[(int) cells];
        owner = new byte[(int) cells];
        random = new Random(seed ^ 0x5DEECE66DL);
        under = new Random(seed * 0x9E3779B97F4A7C15L ^ 0x2545F4914F6CDD1DL);
        hs = height / 160.0; rs = radius / 44.0;
        spineX = new double[height]; spineZ = new double[height]; spineR = new double[height];
    }

    // ------------------------------------------------------------------ trunk
    /** Horizontal-slice stem: helically twisting lobes, bark fissures, knobby noise, hollow core. */
    void stem(double bx, double bz, int y0, int y1, double tx, double tz, double r0, double r1, double flare, double flareLen,
              double taper, int lobes, double lobeAmp, double twist, double gnarl, double fissure, boolean hollow, boolean record, int salt) {
        if (record) { spineBottom = y0; spineTop = Math.min(y1, height - 1); }
        double theta0 = random.nextDouble() * TAU;
        int span = Math.max(1, y1 - y0), fissures = 11 + random.nextInt(5);
        for (int y = y0; y <= y1 && y < height; y++) {
            double u = (y - y0) / (double) span, w = Math.pow(u, 1.6), g = Math.min(1, u * 3);
            double cx = bx + (tx - bx) * w + gnarl * (noise(y * .035, 0, 0, salt) - .5) * 2 * g;
            double cz = bz + (tz - bz) * w + gnarl * (noise(0, y * .035, 0, salt + 1) - .5) * 2 * g;
            double rt = r1 + (r0 - r1) * Math.pow(1 - u, taper) + flare * .6 * Math.exp(-(y - y0) / flareLen);
            if (record && y >= 0) { spineX[y] = cx; spineZ[y] = cz; spineR[y] = rt; }
            double theta = theta0 + twist * TAU * u + 1.2 * (noise(y * .04, 5, 0, salt) - .5);
            double amp = lobeAmp * (1 + 1.4 * Math.exp(-(y - y0) / flareLen));
            double rmax = rt * (1 + amp) + 2;
            boolean solid = !hollow || y - y0 < 5 || y1 - y < 6 || rt < 5;
            double shell = 2.4 + rt * .08;
            for (int x = (int) Math.floor(cx - rmax); x <= (int) Math.ceil(cx + rmax); x++)
                for (int z = (int) Math.floor(cz - rmax); z <= (int) Math.ceil(cz + rmax); z++) {
                    double px = x - cx, pz = z - cz, d = Math.sqrt(px * px + pz * pz);
                    if (d > rmax) continue;
                    double phi = Math.atan2(pz, px);
                    double rb = rt * (1 + amp * ridge(lobes, phi - theta) + amp * .45 * ridge(lobes + 1, phi + theta * .8 + 1.3));
                    double groove = Math.cos(fissures * (phi - theta * .5) + 3 * noise(y * .05, salt, 0, 90));
                    if (groove > .72) rb -= fissure * (groove - .72) / .28;
                    rb += 1.4 * (noise(x * .17, y * .09, z * .17, salt + 3) - .5);
                    if (d <= rb && (solid || d >= rb - shell)) put(x, y, z, LOG);
                }
        }
    }

    /** Fills the spine for trees whose stems are drawn by a shape piece (cluster foot, lattice, torches). */
    void spine(double r, int top) {
        spineBottom = 0; spineTop = Math.min(height - 1, top);
        for (int y = 0; y < height; y++) { spineX[y] = 0; spineZ[y] = 0; spineR[y] = r; }
    }

    void burls(int count) {
        for (int i = 0; i < count; i++) {
            int y = spineBottom + 3 + random.nextInt(Math.max(1, spineTop - spineBottom - 8));
            double a = random.nextDouble() * TAU, r = spineR[y] * .92, s = 1.4 + random.nextDouble() * 2.2;
            sphere(spineX[y] + Math.cos(a) * r, y, spineZ[y] + Math.sin(a) * r, s, LOG);
        }
    }

    /** Round strand of a cluster stem (lattice, torches). */
    void strand(double cx, double cz, int y, double r, int salt) {
        double rmax = r * 1.25 + 1;
        for (int x = (int) Math.floor(cx - rmax); x <= cx + rmax; x++) for (int z = (int) Math.floor(cz - rmax); z <= cz + rmax; z++) {
            double px = x - cx, pz = z - cz, d = Math.hypot(px, pz);
            double rb = r * (1 + .12 * ridge(5, Math.atan2(pz, px) + y * .05)) + 1.0 * (noise(x * .2, y * .1, z * .2, salt) - .5);
            if (d <= rb) put(x, y, z, LOG);
        }
    }

    // ------------------------------------------------------------------ roots
    /** Roots at irregular angles with very different reach. */
    void rootsUneven(int count, double reachLo, double reachHi, double startLo, double startHi, double r0, int style) {
        rootsUneven(count, reachLo, reachHi, startLo, startHi, r0, style, 0, 0);
    }

    /** As above; no root leaves the trunk within gapWidth (radians) around gapAngle, so a passage stays open there. */
    void rootsUneven(int count, double reachLo, double reachHi, double startLo, double startHi, double r0, int style, double gapAngle, double gapWidth) {
        double a = random.nextDouble() * TAU;
        for (int j = 0; j < count; j++) {
            a += TAU / count * (.35 + 1.3 * random.nextDouble());
            if (gapWidth > 0) {
                double d = Math.IEEEremainder(a - gapAngle, TAU);
                if (Math.abs(d) < gapWidth / 2) a = gapAngle + Math.copySign(gapWidth / 2 + .05 + .15 * random.nextDouble(), d == 0 ? 1 : d);
            }
            int y = (int) Math.round(startLo + (startHi - startLo) * random.nextDouble());
            y = Math.max(Math.max(0, spineBottom), Math.min(spineTop - 2, y));
            double sr = spineR[y] * .72, reach = reachLo + (reachHi - reachLo) * Math.pow(random.nextDouble(), .7);
            root(spineX[y] + Math.cos(a) * sr, y, spineZ[y] + Math.sin(a) * sr, a, reach, r0 * (.7 + .5 * random.nextDouble()), style, 0);
        }
    }

    void root(double sx, double sy, double sz, double a, double reach, double r0, int style, int level) {
        double cx = Math.cos(a), cz = Math.sin(a), px = -cz, pz = cx;
        double[] p0 = {sx, sy, sz}, p1, p2, p3 = {sx + cx * reach, 0, sz + cz * reach};
        switch (style) {
            case FIN -> { p1 = new double[]{sx + cx * reach * .18, sy * .62, sz + cz * reach * .18};
                          p2 = new double[]{sx + cx * reach * .55, sy * .10, sz + cz * reach * .55}; }
            case ARCH -> { p1 = new double[]{sx + cx * reach * .35, sy * 1.05, sz + cz * reach * .35};
                           p2 = new double[]{sx + cx * reach * .85, sy * .55, sz + cz * reach * .85}; }
            default -> { p1 = new double[]{sx + cx * reach * .2, sy * .7, sz + cz * reach * .2};
                         p2 = new double[]{sx + cx * reach * .50, sy * .12 + 1, sz + cz * reach * .50}; }
        }
        double wander = reach * .07 * (random.nextDouble() + .4), ph = random.nextDouble() * TAU;
        int steps = (int) (reach * 1.4) + 8;
        double lx = sx, ly = sy, lz = sz, lr = r0;
        int forkAt = level == 0 ? (int) (steps * (.42 + .18 * random.nextDouble())) : -1;
        boolean touched = false;
        for (int s = 1; s <= steps; s++) {
            double t = s / (double) steps;
            double[] p = bezier(p0, p1, p2, p3, t);
            double off = wander * Math.sin(t * TAU * 1.3 + ph) * t;
            double x = p[0] + px * off, z = p[2] + pz * off, y = p[1];
            if (style != ARCH && t > .66) y += (1.0 + r0 * .3) * Math.sin(Math.PI * (t - .66) / .34);
            double r = .7 + (r0 - .7) * Math.pow(1 - t, .85);
            byte m = style == ARCH && (r < 1.7 || y < 3) ? ROOT : LOG;
            tube(lx, ly, lz, lr, x, y, z, r, m, 0);
            if (!touched && y < 1.5) { touched = true; touches.add(new double[]{x, z, a, r}); }
            if (style == FIN && y > .5) tube(x, y, z, Math.max(.6, r * .5), x, 0, z, Math.max(.6, r * .62), LOG, 0);
            else if (style == SURFACE && y < r * 2.5 && y > .5) tube(x, y, z, r * .75, x, 0, z, r * .85, LOG, 0);
            if (s == forkAt) {
                double side = random.nextBoolean() ? 1 : -1;
                root(x, y, z, a + side * (.35 + .3 * random.nextDouble()), reach * (1 - t) * .9 + 4, r * .7, style, level + 1);
            }
            lx = x; ly = y; lz = z; lr = r;
        }
        ends.add(new double[]{lx, lz, a, lr});
    }

    /** Roots dig in: ground contacts sink and fork, tips continue underground, the base flares into a taproot. */
    void underground() {
        if (depth <= 0) return;
        belowOnly = true;
        for (double[] t : touches)
            dive(t[0], .5, t[1], t[2], 4 + under.nextDouble() * 6, Math.max(.9, t[3] * .8), depth * (.5 + .45 * under.nextDouble()), t[3] > 2 ? 2 : 1);
        for (double[] e : ends)
            dive(e[0], .5, e[1], e[2], 3 + under.nextDouble() * 4, .9, depth * (.3 + .4 * under.nextDouble()), 0);
        if (spineTop >= 0) {
            int base = Math.max(0, spineBottom);
            double bx = spineX[base], bz = spineZ[base], br = spineR[base];
            if (spineBottom <= 0) {
                int n = 6 + under.nextInt(4);
                double phase = under.nextDouble() * TAU;
                for (int k = 0; k < n; k++) {
                    double a = phase + k * TAU / n + (under.nextDouble() - .5) * .4;
                    dive(bx + Math.cos(a) * br * .6, .5, bz + Math.sin(a) * br * .6, a, br * .5 + 3 + under.nextDouble() * 3,
                            2.6, depth * (.65 + .35 * under.nextDouble()), 1);
                }
                tube(bx, 0, bz, br * .55, bx + (under.nextDouble() - .5) * 2, -depth + 1, bz + (under.nextDouble() - .5) * 2, 1.0, ROOT, 0);
            } else tube(bx, 0, bz, Math.max(1.5, br * .35), bx, -depth + 1, bz, .9, ROOT, 0);
        }
        belowOnly = false;
    }

    private void dive(double x, double y, double z, double a, double len, double r, double down, int forks) {
        int steps = Math.max(4, (int) Math.ceil(Math.hypot(len, down) / 1.2));
        double lx = x, ly = y, lz = z, lr = r, ang = a;
        int forkAt = forks > 0 ? Math.max(1, steps / 2 - 1 + under.nextInt(3)) : -1;
        for (int s = 1; s <= steps; s++) {
            double t = s / (double) steps;
            ang += (under.nextDouble() - .5) * .35;
            double rr = .55 + (r - .55) * (1 - t), lim = extent - Math.ceil(rr) - 2;
            double x2 = Math.max(-lim, Math.min(lim, lx + Math.cos(ang) * len / steps));
            double z2 = Math.max(-lim, Math.min(lim, lz + Math.sin(ang) * len / steps));
            double y2 = y - down * Math.pow(t, .85);
            tube(lx, ly, lz, lr, x2, y2, z2, rr, ROOT, 0);
            if (s == forkAt) {
                double side = under.nextBoolean() ? 1 : -1;
                dive(x2, y2, z2, ang + side * (.6 + .5 * under.nextDouble()), len * (1 - t) * .9 + 1.5, rr * .8,
                        Math.max(1.5, down * (1 - t) * .9 + under.nextDouble() * 2), forks - 1);
            }
            lx = x2; ly = y2; lz = z2; lr = rr;
        }
    }

    // ------------------------------------------------------------------ crown skeleton
    int addNode(double x, double y, double z, int parent, int limb, boolean isSeed) {
        if (nodes == nx.length) {
            int n = nodes * 2;
            nx = Arrays.copyOf(nx, n); ny = Arrays.copyOf(ny, n); nz = Arrays.copyOf(nz, n); nt = Arrays.copyOf(nt, n); nr = Arrays.copyOf(nr, n);
            npar = Arrays.copyOf(npar, n); nlimb = Arrays.copyOf(nlimb, n); nchild = Arrays.copyOf(nchild, n);
            nseed = Arrays.copyOf(nseed, n); nhidden = Arrays.copyOf(nhidden, n);
        }
        nx[nodes] = x; ny[nodes] = y; nz[nodes] = z; npar[nodes] = parent; nlimb[nodes] = limb; nseed[nodes] = isSeed;
        if (parent >= 0) nchild[parent]++;
        return nodes++;
    }

    void seedLimb(double[] p0, double[] p1, double[] p2, double[] p3, int limb) {
        double step = 2.2, acc = 0;
        double[] last = p0;
        int prev = addNode(p0[0], p0[1], p0[2], -1, limb, true);
        List<Integer> chain = new ArrayList<>(List.of(prev));
        for (int i = 1; i <= 240; i++) {
            double[] p = bezier(p0, p1, p2, p3, i / 240.0);
            acc += Math.sqrt(sq(p[0] - last[0]) + sq(p[1] - last[1]) + sq(p[2] - last[2]));
            last = p;
            if (acc >= step || i == 240) { prev = addNode(p[0], p[1], p[2], prev, limb, true); chain.add(prev); acc = 0; }
        }
        for (int i = 0; i < chain.size(); i++) nt[chain.get(i)] = i / (double) Math.max(1, chain.size() - 1);
    }

    /** A limb from the spine at height {@code ys} out to {@code dist} at height {@code yt}. */
    void majorLimb(double a, int ys, double dist, double yt, double sweep, double droop, int id) {
        ys = Math.max(spineBottom + 2, Math.min(spineTop - 1, ys));
        double cx = Math.cos(a), cz = Math.sin(a), px = -cz, pz = cx;
        double[] p0 = {spineX[ys] + cx * spineR[ys] * .45, ys, spineZ[ys] + cz * spineR[ys] * .45};
        double j = (random.nextDouble() - .5) * dist * .25;
        double[] p1 = {p0[0] + cx * dist * .30 + px * j, ys + (yt - ys) * sweep, p0[2] + cz * dist * .30 + pz * j};
        double[] p3 = {spineX[ys] + cx * dist, yt, spineZ[ys] + cz * dist};
        double[] p2 = {p3[0] - cx * dist * .25 - px * j, yt - droop * dist, p3[2] - cz * dist * .25 - pz * j};
        seedLimb(p0, p1, p2, p3, id);
    }

    /** Hidden seed chain along a leaning stem, so the colonisation grows from it. */
    void seedChain(double bx, double bz, double tx, double tz, int y0, int y1, int from, int limb) {
        int prev = -1;
        for (int y = Math.max(y0, from); y <= y1; y += 3) {
            double u = (y - y0) / (double) Math.max(1, y1 - y0), w = Math.pow(u, 1.6);
            prev = addNode(bx + (tx - bx) * w, y, bz + (tz - bz) * w, prev, limb, true); nhidden[prev] = true; nt[prev] = u;
        }
    }

    /** Space colonisation (Runions et al.): attraction points in the crown envelope pull new nodes out of the limbs. */
    void colonize(Envelope env, double yMin, double yMax, double rMax, int count, double trop, double wobble) {
        count = (int) (count * Math.max(.25, rs * rs * Math.min(1.3, hs)));
        double step = 2.2, di = Math.max(12, radius * .38), dk = 4.6, di2 = di * di, dk2 = dk * dk;
        double[] ax = new double[count], ay = new double[count], az = new double[count];
        int n = 0;
        for (int tries = 0; tries < count * 60 && n < count; tries++) {
            double x = (random.nextDouble() * 2 - 1) * rMax, z = (random.nextDouble() * 2 - 1) * rMax, y = yMin + random.nextDouble() * (yMax - yMin);
            if (x * x + z * z <= rMax * rMax && env.inside(x, y, z)) { ax[n] = x; ay[n] = y; az[n] = z; n++; }
        }
        final int points = n;
        int gx = (int) Math.ceil(size / di) + 2, gy = (int) Math.ceil((height + depth) / di) + 2;
        int[] cellOf = new int[points], start = new int[gx * gy * gx + 1], items = new int[points];
        for (int p = 0; p < points; p++) { cellOf[p] = cell(ax[p], ay[p], az[p], di, gx, gy); start[cellOf[p] + 1]++; }
        for (int c = 0; c < gx * gy * gx; c++) start[c + 1] += start[c];
        int[] fill = Arrays.copyOf(start, start.length);
        for (int p = 0; p < points; p++) items[fill[cellOf[p]]++] = p;
        boolean[] alive = new boolean[points]; Arrays.fill(alive, true);
        int[] closest = new int[points]; Arrays.fill(closest, -1);
        double[] cd = new double[points]; Arrays.fill(cd, di2);
        java.util.function.IntConsumer update = node -> {
            int cx = (int) Math.floor((nx[node] + extent) / di), cy = (int) Math.floor((ny[node] + depth) / di), cz = (int) Math.floor((nz[node] + extent) / di);
            for (int x = cx - 1; x <= cx + 1; x++) for (int y = cy - 1; y <= cy + 1; y++) for (int z = cz - 1; z <= cz + 1; z++) {
                if (x < 0 || y < 0 || z < 0 || x >= gx || y >= gy || z >= gx) continue;
                int c = (x * gy + y) * gx + z;
                for (int i = start[c]; i < start[c + 1]; i++) {
                    int p = items[i];
                    if (!alive[p]) continue;
                    double d2 = sq(ax[p] - nx[node]) + sq(ay[p] - ny[node]) + sq(az[p] - nz[node]);
                    if (d2 < dk2) alive[p] = false;
                    else if (d2 < cd[p]) { cd[p] = d2; closest[p] = node; }
                }
            }
        };
        for (int i = 0; i < nodes; i++) if (!nhidden[i] || i % 2 == 0) update.accept(i);
        double[] sx = new double[0], sy = new double[0], sz = new double[0];
        int maxIter = (int) (radius * 1.6 / step) + 40;
        for (int iter = 0; iter < maxIter && nodes < 90_000; iter++) {
            if (sx.length < nodes) { sx = new double[nodes * 2]; sy = new double[nodes * 2]; sz = new double[nodes * 2]; }
            List<Integer> touched = new ArrayList<>();
            for (int p = 0; p < points; p++) {
                if (!alive[p] || closest[p] < 0) continue;
                int node = closest[p]; double d = Math.sqrt(cd[p]);
                if (sx[node] == 0 && sy[node] == 0 && sz[node] == 0) touched.add(node);
                sx[node] += (ax[p] - nx[node]) / d + 1e-9; sy[node] += (ay[p] - ny[node]) / d; sz[node] += (az[p] - nz[node]) / d;
            }
            if (touched.isEmpty()) break;
            Collections.sort(touched);
            int first = nodes;
            for (int node : touched) {
                double len = Math.sqrt(sq(sx[node]) + sq(sy[node]) + sq(sz[node]));
                double dx = sx[node] / len, dy = sy[node] / len + trop, dz = sz[node] / len;
                dx += wobble * (hash(node, iter, 1, 50) - .5); dy += wobble * (hash(node, iter, 2, 50) - .5); dz += wobble * (hash(node, iter, 3, 50) - .5);
                sx[node] = sy[node] = sz[node] = 0;
                double l = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (l < 1e-6 || nchild[node] >= 4) continue;
                double x = nx[node] + dx / l * step, y = ny[node] + dy / l * step, z = nz[node] + dz / l * step;
                if (y < 2 || y > height - 3) continue;
                addNode(x, y, z, node, nlimb[node], false);
            }
            for (int i = first; i < nodes; i++) update.accept(i);
        }
    }

    private int cell(double x, double y, double z, double di, int gx, int gy) {
        int cx = (int) Math.floor((x + extent) / di), cy = (int) Math.floor((y + depth) / di), cz = (int) Math.floor((z + extent) / di);
        cx = Math.max(0, Math.min(gx - 1, cx)); cy = Math.max(0, Math.min(gy - 1, cy)); cz = Math.max(0, Math.min(gx - 1, cz));
        return (cx * gy + cy) * gx + cz;
    }

    /** Pipe model (exponent 2.4) thickness, branch voxels and clumped leaf pads with crown shyness. */
    void finishSkeleton(double limbR, double leaf, double flat, double holes, boolean drawSeeds) {
        double e = 2.4;
        double[] acc = new double[nodes];
        for (int i = nodes - 1; i >= 0; i--) {
            nr[i] = acc[i] == 0 ? 1 : Math.pow(acc[i], 1 / e);
            if (npar[i] >= 0) acc[npar[i]] += Math.pow(nr[i], e);
        }
        double sum = 0; int roots = 0;
        for (int i = 0; i < nodes; i++) if (npar[i] < 0) { sum += nr[i]; roots++; }
        double mean = Math.max(1, sum / Math.max(1, roots));
        for (int i = 0; i < nodes; i++) {
            nr[i] = Math.min(limbR * 1.2, limbR * Math.pow(nr[i] / mean, 1.45));
            if (nseed[i]) nr[i] = Math.min(nr[i], limbR * (1.2 - .65 * nt[i]));
            if (npar[i] >= 0) nr[i] = Math.min(nr[i], nr[npar[i]]);
        }
        for (int i = 0; i < nodes; i++) {
            int p = npar[i];
            if (p < 0 || nhidden[i] || nr[i] < .62) continue;
            tube(nx[p], ny[p], nz[p], Math.max(.72, nr[p]), nx[i], ny[i], nz[i], Math.max(.72, nr[i]), LOG, 0);
        }
        leafHoles = holes;
        for (int i = 0; i < nodes; i++) {
            if (nhidden[i] && nchild[i] > 0) continue;
            int own = nlimb[i] % 120 + 1;
            if (nchild[i] == 0) {
                double r = leaf * (.8 + .4 * hash(i, 0, 0, 60));
                cluster(nx[i], ny[i] + r * flat * .3, nz[i], r, flat, own);
            } else if (nr[i] < 1.0 && hash(i, 0, 0, 61) < .3) cluster(nx[i], ny[i] + 1, nz[i], leaf * .7, flat, own);
        }
    }

    /** Clears the skeleton so a second crown piece starts fresh (its own limbs and attraction points). */
    void resetSkeleton() { nodes = 0; Arrays.fill(nchild, 0); }

    void spruceBranch(int y, double a, double len, double rel, int own) {
        double dx = Math.cos(a), dz = Math.sin(a), r = spineR[y];
        double droop = len * (.34 - .2 * rel), lift = len * .17, rb0 = .9 + len / 13;
        double lx = spineX[y] + dx * r * .5, ly = y, lz = spineZ[y] + dz * r * .5, lr = rb0;
        int steps = (int) (len / 1.6) + 2;
        double wob = random.nextDouble() * TAU;
        for (int s = 1; s <= steps; s++) {
            double t = s / (double) steps;
            double d = r * .5 + (len + r * .5) * t, side = Math.sin(t * 3 + wob) * len * .05;
            double x = spineX[y] + dx * d - dz * side, z = spineZ[y] + dz * d + dx * side;
            double yy = y - droop * Math.pow(t, 1.3) + lift * Math.pow(t, 4);
            double rr = Math.max(.72, rb0 * (1 - t * .75));
            tube(lx, ly, lz, lr, x, yy, z, rr, LOG, 0);
            if (t > .12) tube(lx, ly, lz, 1.6 + .8 * (1 - t), x, yy, z, 1.5 + .8 * (1 - t), LEAF, own);
            if (s % 2 == 0 && t > .15 && t < .96) for (int sgn = -1; sgn <= 1; sgn += 2) {
                double la = a + sgn * (.95 + .25 * hash(s, sgn, own, 70));
                double ll = 1.5 + len * (1 - t) * .42;
                double ex = x + Math.cos(la) * ll, ez = z + Math.sin(la) * ll, ey = yy - ll * .45;
                if (ll > 5) tube(x, yy, z, .72, x + Math.cos(la) * ll * .6, yy - ll * .25, z + Math.sin(la) * ll * .6, .72, LOG, 0);
                tube(x, yy, z, 1.4, ex, ey, ez, 1.1, LEAF, own);
                int hang = (int) (hash(s, sgn, own, 71) * 6);
                for (int k = 1; k <= hang; k++) putLeaf((int) Math.floor(ex), (int) Math.floor(ey) - 1 - k, (int) Math.floor(ez), own);
            }
            lx = x; ly = yy; lz = z; lr = rr;
        }
        cluster(lx, ly + .5, lz, 2.6, .8, own);
    }

    // ------------------------------------------------------------------ details
    void aerialRoots(int count, boolean mangrove) {
        double minH = height * .30, maxH = height * .72, inner = spineR[Math.max(spineBottom, 0)] + 7;
        double spacing = sq(8);
        List<Integer> candidates = new ArrayList<>();
        for (int i = 0; i < nodes; i++) {
            double d = Math.sqrt(nx[i] * nx[i] + nz[i] * nz[i]);
            if (!nhidden[i] && nr[i] >= .9 && nr[i] <= 3.2 && ny[i] >= minH && ny[i] <= maxH && d >= inner && d <= radius * .85) candidates.add(i);
        }
        Collections.shuffle(candidates, random);
        List<double[]> chosen = new ArrayList<>();
        for (int i : candidates) {
            if (chosen.size() >= count) break;
            boolean near = false;
            for (double[] c : chosen) if (sq(c[0] - nx[i]) + sq(c[1] - nz[i]) < spacing) { near = true; break; }
            if (near) continue;
            chosen.add(new double[]{nx[i], nz[i]});
            boolean ground = random.nextDouble() < .72;
            double r = ground ? .75 + random.nextDouble() * 1.4 : .72, end = ground ? 0 : ny[i] * (.35 + .4 * random.nextDouble());
            double x = nx[i], z = nz[i], y = ny[i];
            while (y > end) {
                double ny2 = Math.max(end, y - 4);
                double x2 = x + (noise(x * .3, ny2 * .1, z * .3, 91) - .5) * 1.2, z2 = z + (noise(z * .3, ny2 * .1, x * .3, 92) - .5) * 1.2;
                tube(x, y, z, r, x2, ny2, z2, r, mangrove && (ny2 < 4 || r < 1.2) ? ROOT : LOG, 0);
                x = x2; z = z2; y = ny2;
            }
            if (ground && r > 1.2) sphere(x, .5, z, r * 1.9, mangrove ? ROOT : LOG);
        }
    }

    /** Logs showing an end-grain face become all-bark wood blocks, so branches never show tree rings. */
    void barkPass() {
        for (int y = 0; y < height; y++) for (int x = -extent; x < extent; x++) for (int z = -extent; z < extent; z++) {
            int i = index(x, y, z);
            if (grid[i] != LOG) continue;
            if (!wood(at(x, y + 1, z)) || y > 0 && !wood(at(x, y - 1, z))) grid[i] = BARK;
        }
    }

    void moss(double threshold, double maxY) {
        for (int y = 6; y < Math.min(height - 1, maxY); y++) for (int x = -extent; x < extent; x++) for (int z = -extent; z < extent; z++) {
            if (!wood(at(x, y, z)) || at(x, y + 1, z) != EMPTY) continue;
            if (noise(x * .11, y * .11, z * .11, 41) > threshold) put(x, y + 1, z, CARPET);
        }
    }

    void trunkVines(double density) {
        for (int y = Math.max(1, spineBottom); y <= spineTop; y++) {
            double r = spineR[y] * 1.6 + 3;
            for (int x = (int) Math.floor(spineX[y] - r); x <= (int) Math.ceil(spineX[y] + r); x++)
                for (int z = (int) Math.floor(spineZ[y] - r); z <= (int) Math.ceil(spineZ[y] + r); z++) {
                    if (!inBounds(x, y, z) || at(x, y, z) != EMPTY) continue;
                    if (!(wood(at(x + 1, y, z)) || wood(at(x - 1, y, z)) || wood(at(x, y, z + 1)) || wood(at(x, y, z - 1)))) continue;
                    if (noise(x * .16, y * .045, z * .16, 31) > 1 - density) put(x, y, z, VINE);
                }
        }
    }

    /**
     * Curtains hanging from the underside of the crown. {@code clump} 0 spreads them evenly; higher values gather them
     * into separate clumps with open gaps between (a noise threshold), and the clumps hang longer.
     */
    void drapes(byte material, double prob, int minLen, int maxLen, double edgeFrom, boolean beside, double clump, double clear) {
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        double scaleLen = Math.max(.4, hs);
        for (int x = -extent; x < extent; x++) for (int z = -extent; z < extent; z++) {
            double dist = Math.sqrt(sq(x) + sq(z)) / radius;
            if (dist < edgeFrom || Math.hypot(x, z) < clear) continue;
            int low = -1;
            for (int y = 1; y < height; y++) { byte b = at(x, y, z); if (b == LEAF || b == LEAF2 || b == LEAF3) { low = y; break; } }
            if (low < 3) continue;
            double c = noise(x * .14, 0, z * .14, 33);
            double weight;
            if (clump > 0) {
                double big = noise(x * .045, 0, z * .045, 37);
                if (big < clump) continue;
                weight = 1.2 + 2.0 * (big - clump) / Math.max(.05, 1 - clump);
            } else weight = .4 + 1.4 * c;
            if (hash(x, low, z, 34) >= prob * weight) continue;
            int len = (int) Math.round((minLen + hash(x, low, z, 35) * (maxLen - minLen)) * scaleLen * (.6 + .8 * c));
            int cx = x, cz = z, y0 = low - 1;
            if (beside) {
                int[] d = dirs[(int) (hash(x, low, z, 36) * 4)];
                cx = x + d[0]; cz = z + d[1]; y0 = low;
                if (!inBounds(cx, y0, cz) || at(cx, y0, cz) != EMPTY) continue;
            }
            for (int n = 0; n < len; n++) {
                int y = y0 - n;
                if (y < 2 || at(cx, y, cz) != EMPTY) break;
                put(cx, y, cz, material);
            }
        }
    }

    // ------------------------------------------------------------------ voxels
    void sphere(double cx, double cy, double cz, double r, byte m) { tube(cx, cy, cz, r, cx, cy, cz, r, m, 0); }

    void tube(double ax, double ay, double az, double ar, double bx, double by, double bz, double br, byte m, int own) {
        double dx = bx - ax, dy = by - ay, dz = bz - az, len2 = dx * dx + dy * dy + dz * dz, mr = Math.max(ar, br);
        int x0 = (int) Math.floor(Math.min(ax, bx) - mr), x1 = (int) Math.floor(Math.max(ax, bx) + mr);
        int y0 = Math.max(wood(m) ? -depth : 0, (int) Math.floor(Math.min(ay, by) - mr)), y1 = (int) Math.floor(Math.max(ay, by) + mr);
        int z0 = (int) Math.floor(Math.min(az, bz) - mr), z1 = (int) Math.floor(Math.max(az, bz) + mr);
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) {
            double px = x - ax, py = y + .5 - ay, pz = z - az;
            double t = len2 < 1e-9 ? 0 : Math.max(0, Math.min(1, (px * dx + py * dy + pz * dz) / len2));
            double r = ar + (br - ar) * t;
            if (sq(px - dx * t) + sq(py - dy * t) + sq(pz - dz * t) > r * r) continue;
            if (m == LEAF) { if (hash(x, y, z, 7) >= leafHoles) putLeaf(x, y, z, own); }
            else put(x, y, z, m);
        }
    }

    /** Noise-perturbed, flat-bottomed leaf pad. */
    void cluster(double cx, double cy, double cz, double r, double flat, int own) {
        double ry = r * flat;
        cy = Math.min(cy, height - 1 - ry * .95); // crowns end at the tree height instead of being cut flat
        for (int x = (int) Math.floor(cx - r * 1.3); x <= (int) Math.ceil(cx + r * 1.3); x++)
            for (int y = Math.max(0, (int) Math.floor(cy - ry * 1.3)); y <= (int) Math.ceil(cy + ry * 1.3); y++)
                for (int z = (int) Math.floor(cz - r * 1.3); z <= (int) Math.ceil(cz + r * 1.3); z++) {
                    double dx = (x - cx) / r, dy = (y + .5 - cy) / ry, dz = (z - cz) / r;
                    if (dy < 0) dy *= 1.35;
                    double d2 = dx * dx + dy * dy + dz * dz;
                    if (d2 > 1.7) continue;
                    if (Math.sqrt(d2) > .72 + .55 * noise(x * .23, y * .23, z * .23, 11)) continue;
                    if (hash(x, y, z, 13) < leafHoles) continue;
                    putLeaf(x, y, z, own);
                }
    }

    final boolean inBounds(int x, int y, int z) { return x >= -extent && x < extent && z >= -extent && z < extent && y >= -depth && y < height; }
    final int index(int x, int y, int z) { return ((y + depth) * size + x + extent) * size + z + extent; }
    final byte at(int x, int y, int z) { return inBounds(x, y, z) ? grid[index(x, y, z)] : EMPTY; }
    final void set(int x, int y, int z, byte m) { if (inBounds(x, y, z)) grid[index(x, y, z)] = m; }
    static boolean wood(byte b) { return b == LOG || b == BARK || b == ROOT; }
    static boolean leafy(byte b) { return b == LEAF || b == LEAF2 || b == LEAF3 || b == VINE || b == HANG || b == SNOW || b == GLOWV || b == HROOT || b == PROPAGULE; }
    static boolean leaves(byte b) { return b == LEAF || b == LEAF2 || b == LEAF3; }
    static boolean decoration(byte b) { return b == FROG || b == TERRA || b == CHAR1 || b == CHAR2; }

    void put(int x, int y, int z, byte m) {
        // Only wood goes underground (down to depth); foliage, vines and moss stay above the planting level.
        if (y < (wood(m) ? -depth : 0) || belowOnly && y >= 0) return;
        if (y >= height) { clippedTop++; return; }
        if (!inBounds(x, y, z)) { clipped++; return; }
        int i = index(x, y, z);
        byte c = grid[i];
        if (wood(m) ? !wood(c) && !decoration(c) : c == EMPTY) grid[i] = m;
    }

    void putLeaf(int x, int y, int z, int own) {
        if (y < 0) return;
        if (y >= height) { clippedTop++; return; }
        if (!inBounds(x, y, z)) { clipped++; return; }
        int i = index(x, y, z);
        if (grid[i] != EMPTY) return;
        if (own != 0) for (int[] d : NEIGHBOURS) {
            int ax = x + d[0], ay = y + d[1], az = z + d[2];
            if (!inBounds(ax, ay, az)) continue;
            int j = index(ax, ay, az);
            if (grid[j] == LEAF && owner[j] != 0 && owner[j] != own) return;
        }
        grid[i] = LEAF; owner[i] = (byte) own;
    }
    static final int[][] NEIGHBOURS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /** Clears foliage around a segment (bare dead wood, sky windows, clear zones). */
    void clearLeaves(double ax, double ay, double az, double bx, double by, double bz, double r) {
        double dx = bx - ax, dy = by - ay, dz = bz - az, len2 = dx * dx + dy * dy + dz * dz;
        for (int x = (int) Math.floor(Math.min(ax, bx) - r); x <= Math.max(ax, bx) + r; x++)
            for (int y = (int) Math.floor(Math.min(ay, by) - r); y <= Math.max(ay, by) + r; y++)
                for (int z = (int) Math.floor(Math.min(az, bz) - r); z <= Math.max(az, bz) + r; z++) {
                    if (!inBounds(x, y, z)) continue;
                    double px = x + .5 - ax, py = y + .5 - ay, pz = z + .5 - az;
                    double t = len2 < 1e-9 ? 0 : Math.max(0, Math.min(1, (px * dx + py * dy + pz * dz) / len2));
                    if (sq(px - dx * t) + sq(py - dy * t) + sq(pz - dz * t) > r * r) continue;
                    int i = index(x, y, z);
                    if (leafy(grid[i])) grid[i] = EMPTY;
                }
    }

    void bezierTube(double[] p0, double[] p1, double[] p2, double[] p3, double r0, double r1, byte m) {
        double[] last = p0; int steps = 60;
        for (int i = 1; i <= steps; i++) {
            double t = i / (double) steps; double[] p = bezier(p0, p1, p2, p3, t);
            tube(last[0], last[1], last[2], r0 + (r1 - r0) * (t - 1.0 / steps), p[0], p[1], p[2], r0 + (r1 - r0) * t, m, 0);
            last = p;
        }
    }

    // ------------------------------------------------------------------ math
    static double sq(double v) { return v * v; }
    /** Narrow ridges with broad valleys in -1..1: fused strands rather than a sine-smooth column. */
    static double ridge(int lobes, double angle) { return 2 * Math.pow((1 + Math.cos(lobes * angle)) / 2, 2.2) - 1; }
    static double[] bezier(double[] a, double[] b, double[] c, double[] d, double t) {
        double u = 1 - t, w0 = u * u * u, w1 = 3 * u * u * t, w2 = 3 * u * t * t, w3 = t * t * t;
        return new double[]{a[0] * w0 + b[0] * w1 + c[0] * w2 + d[0] * w3, a[1] * w0 + b[1] * w1 + c[1] * w2 + d[1] * w3, a[2] * w0 + b[2] * w1 + c[2] * w2 + d[2] * w3};
    }
    static long mix(long h) {
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33; return h;
    }
    final double hash(int x, int y, int z, int salt) {
        return (mix(seed + x * 0x9E3779B97F4A7C15L + y * 0xC2B2AE3D27D4EB4FL + z * 0x165667B19E3779F9L + salt * 0x27D4EB2F165667C5L) >>> 11) * 0x1.0p-53;
    }
    final double noise(double x, double y, double z, int salt) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y), zi = (int) Math.floor(z);
        double fx = x - xi, fy = y - yi, fz = z - zi;
        fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy); fz = fz * fz * (3 - 2 * fz);
        double c00 = lerp(hash(xi, yi, zi, salt), hash(xi + 1, yi, zi, salt), fx), c10 = lerp(hash(xi, yi + 1, zi, salt), hash(xi + 1, yi + 1, zi, salt), fx);
        double c01 = lerp(hash(xi, yi, zi + 1, salt), hash(xi + 1, yi, zi + 1, salt), fx), c11 = lerp(hash(xi, yi + 1, zi + 1, salt), hash(xi + 1, yi + 1, zi + 1, salt), fx);
        return lerp(lerp(c00, c10, fy), lerp(c01, c11, fy), fz);
    }
    static double lerp(double a, double b, double t) { return a + (b - a) * t; }
}
