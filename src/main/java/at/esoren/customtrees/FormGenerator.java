package at.esoren.customtrees;

import at.esoren.customtrees.TreeForm.Anchor;
import at.esoren.customtrees.TreeForm.Crown;
import at.esoren.customtrees.TreeForm.RootStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.bukkit.Axis;
import org.bukkit.block.BlockFace;

/**
 * The parametric tree generator (1.52.0): builds a {@link TreeForm} into a {@link BlockPlan}. Pure and deterministic:
 * the same form, random seed and position give the same tree. Wood is always drawn as connected lines from the trunk
 * (26-neighbourhood), so timber sees one tree; leaves farther than 6 from wood are dropped by {@link BlockPlan#finish};
 * the form's limits (logs, radius, height) are never exceeded: a branch that would pass them simply ends.
 */
final class FormGenerator {
    /** Height of the ground below a column, or {@link Integer#MIN_VALUE} when unknown (then the base level is used). */
    @FunctionalInterface
    interface Ground {
        int top(int x, int z);

        Ground FLAT = (x, z) -> Integer.MIN_VALUE;
    }

    /** Where wood or roots may go (the world pass keeps them off other trees' wood); a branch ends at a refused cell. */
    @FunctionalInterface
    interface Space {
        boolean wood(int x, int y, int z);

        Space ANY = (x, y, z) -> true;
    }

    private final TreeForm form;
    private final Random random;
    private final int bx, by, bz, width;
    private final double cx, cz;
    private final Ground ground;
    private final Space space;
    private final BlockPlan plan = new BlockPlan();
    private int wood;
    /** Trunk logs in order from the foot up (one column per layer, the north-west one for width 2). */
    private final List<int[]> trunk = new ArrayList<>();
    private final List<int[]> branchEnds = new ArrayList<>(), forkEnds = new ArrayList<>();
    private int top, trunkHeight;
    private int[] topAt;

    private FormGenerator(TreeForm form, Random random, int x, int y, int z, int width, Ground ground, Space space) {
        this.space = space == null ? Space.ANY : space;
        this.form = form;
        this.random = random;
        this.bx = x; this.by = y; this.bz = z;
        this.width = form.trunk().width() == 0 ? Math.max(1, Math.min(2, width)) : form.trunk().width();
        this.cx = x + (this.width - 1) / 2.0;
        this.cz = z + (this.width - 1) / 2.0;
        this.ground = ground == null ? Ground.FLAT : ground;
    }

    /**
     * The tree of {@code form} with its base (lowest trunk block; the north-west one of a 2x2 trunk) at {@code x y z};
     * {@code width} is the replaced tree's trunk width, used when the form says width 0.
     */
    static BlockPlan build(TreeForm form, Random random, int x, int y, int z, int width, Ground ground) {
        return build(form, random, x, y, z, width, ground, Space.ANY);
    }

    /** As {@link #build(TreeForm, Random, int, int, int, int, Ground)}; wood and roots only where {@code space} allows. */
    static BlockPlan build(TreeForm form, Random random, int x, int y, int z, int width, Ground ground, Space space) {
        return new FormGenerator(form, random, x, y, z, width, ground, space).run();
    }

    private BlockPlan run() {
        int lift = form.roots().style() == RootStyle.ARCH ? form.roots().lift().rollInt(random) : 0;
        trunk(lift);
        forks();
        branches();
        if (form.roots().style() == RootStyle.ARCH) arches(lift);
        else if (form.roots().style() == RootStyle.BUTTRESS) buttresses();
        for (Crown piece : form.crown()) crown(piece);
        extras();
        return plan;
    }

    // ------------------------------------------------------------------------------------------------ limits

    private boolean inside(int x, int y, int z) {
        TreeForm.Limits l = form.limits();
        return Math.abs(x - cx) <= l.maxRadius() + 0.5 && Math.abs(z - cz) <= l.maxRadius() + 0.5 && y - by < l.maxHeight() && y >= by - 12;
    }

    /** Places wood; false (nothing placed) past a limit. */
    private boolean wood(int x, int y, int z, Axis axis, boolean bark) {
        StructureKey key = new StructureKey(x, y, z);
        BlockPlan.Cell old = plan.cells.get(key.pos());
        if (old != null && old.wood()) return true;
        if (!inside(x, y, z) || wood >= form.limits().maxLogs() || !space.wood(x, y, z)) return false;
        if (bark && form.palette().wood() != form.palette().log()) plan.solid(x, y, z, BlockPlan.Cell.WOOD);
        else plan.log(x, y, z, axis);
        wood++;
        return true;
    }

    /** Chance to leave out any crown cell of the piece being drawn (airy crowns). */
    private double sparse;

    private void leaf(int x, int y, int z) {
        if (!inside(x, y, z)) return;
        if (sparse > 0 && random.nextDouble() < sparse) return;
        if (form.palette().caps()) { plan.cap(x, y, z); return; }
        boolean flowering = form.palette().flowering() != null && random.nextDouble() < form.palette().floweringShare();
        plan.leaf(x, y, z, flowering);
    }

    private record StructureKey(int x, int y, int z) {
        Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos pos() {
            return new Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos(x, y, z);
        }
    }

    // ------------------------------------------------------------------------------------------------ wood

    private static final int[][] EIGHT = {{1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}};

    private void trunk(int lift) {
        TreeForm.Trunk t = form.trunk();
        trunkHeight = Math.max(2, Math.min((width > 1 ? t.heightWide() : t.height()).rollInt(random), form.limits().maxHeight() - 3));
        double lean = t.lean().roll(random);
        int from = (int) Math.round(t.leanFrom().roll(random) * trunkHeight);
        int[] dir = EIGHT[random.nextInt(8)];
        int ox = 0, oz = 0;
        int y0 = by + lift;
        for (int dy = 0; dy < trunkHeight; dy++) {
            if (lean > 0 && dy > from) {
                int shift = (int) Math.floor(lean * (dy - from) / Math.max(1, trunkHeight - 1 - from) + 1e-9);
                ox = dir[0] * shift;
                oz = dir[1] * shift;
            }
            boolean placed = true;
            for (int wx = 0; wx < width; wx++) for (int wz = 0; wz < width; wz++)
                placed &= wood(bx + ox + wx, y0 + dy, bz + oz + wz, Axis.Y, false);
            if (!placed) break;
            trunk.add(new int[] {bx + ox, y0 + dy, bz + oz});
        }
        int[] last = trunk.isEmpty() ? new int[] {bx, y0, bz} : trunk.getLast();
        top = last[1];
        topAt = new int[] {last[0], last[1], last[2]};
    }

    /** Draws wood from {@code start} outward along azimuth {@code angle}; returns the last block placed. */
    private int[] line(int[] start, double angle, double length, double rise) {
        double x = start[0] + 0.5, y = start[1] + 0.5, z = start[2] + 0.5;
        double dx = Math.cos(angle), dz = Math.sin(angle);
        double step = Math.max(Math.abs(dx), Math.abs(dz));
        dx /= step; dz /= step; // one block per step on the main axis keeps the line 26-connected
        int[] last = start;
        int n = (int) Math.round(length);
        for (int i = 0; i < n; i++) {
            double ny = y + rise;
            // a steep rise first goes up in its own column
            while (ny - y > 1) { y += 1; if (!wood((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z), Axis.Y, false)) return last; last = new int[] {(int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)}; }
            x += dx; z += dz; y = ny;
            int px = (int) Math.floor(x), py = (int) Math.floor(y), pz = (int) Math.floor(z);
            Axis axis = rise >= 1 ? Axis.Y : Math.abs(dx) >= Math.abs(dz) ? Axis.X : Axis.Z;
            if (!wood(px, py, pz, axis, false)) return last;
            last = new int[] {px, py, pz};
        }
        return last;
    }

    private void forks() {
        TreeForm.Trunk t = form.trunk();
        int forks = t.forks().rollInt(random);
        double start = random.nextDouble() * Math.PI * 2;
        for (int i = 0; i < forks; i++) {
            double angle = start + i * Math.PI * 2 / forks + (random.nextDouble() - .5) * .8;
            int[] end = line(topAt, angle, t.forkLength().roll(random), t.forkRise().roll(random));
            forkEnds.add(end);
            top = Math.max(top, end[1]);
        }
    }

    private void branches() {
        TreeForm.Branches b = form.branches();
        int count = b.count().rollInt(random);
        if (count == 0 || trunk.isEmpty()) return;
        double start = random.nextDouble() * Math.PI * 2;
        for (int i = 0; i < count; i++) {
            int layer = Math.max(0, Math.min(trunk.size() - 1, (int) Math.round(b.start().roll(random) * (trunk.size() - 1))));
            int[] from = trunk.get(layer);
            double angle = start + i * (Math.PI * 2 / count) + (random.nextDouble() - .5) * .9;
            // a 2x2 trunk: start from the block of the square that faces the branch
            int[] at = {from[0] + (width > 1 && Math.cos(angle) > 0 ? 1 : 0), from[1], from[2] + (width > 1 && Math.sin(angle) > 0 ? 1 : 0)};
            double length = b.length().roll(random), rise = b.rise().roll(random);
            int[] end = line(at, angle, length, rise);
            if (end != at) branchEnds.add(end);
            int subs = b.sub().rollInt(random);
            for (int k = 0; k < subs && length >= 3; k++) {
                // a sub-branch from the middle of the branch, half as long, turned to one side
                int[] mid = line(at, angle, Math.ceil(length / 2), rise);
                int[] sub = line(mid, angle + (random.nextBoolean() ? .8 : -.8), length / 2, rise + .2);
                if (sub != mid) branchEnds.add(sub);
            }
            top = Math.max(top, end[1]);
        }
    }

    private void buttresses() {
        TreeForm.Roots r = form.roots();
        int count = r.count().rollInt(random);
        double start = random.nextDouble() * Math.PI * 2;
        for (int i = 0; i < count; i++) {
            double angle = start + i * Math.PI * 2 / Math.max(1, count) + (random.nextDouble() - .5) * .6;
            int reach = Math.max(1, r.reach().rollInt(random));

            for (int k = 1; k <= reach; k++) {
                int x = (int) Math.round(cx + Math.cos(angle) * (width / 2.0 + k - .5)), z = (int) Math.round(cz + Math.sin(angle) * (width / 2.0 + k - .5));
                if (!wood(x, by, z, Axis.Y, true)) break;
                if (k == 1 && reach > 1) wood(x, by + 1, z, Axis.Y, true);
            }
        }
    }

    /** Mangrove: a column of roots under the lifted trunk and arches out and down to the ground. */
    private void arches(int lift) {
        TreeForm.Roots r = form.roots();
        for (int dy = 0; dy < lift; dy++)
            for (int wx = 0; wx < width; wx++) for (int wz = 0; wz < width; wz++) root(bx + wx, by + dy, bz + wz);
        int count = r.count().rollInt(random);
        double start = random.nextDouble() * Math.PI * 2;
        int y0 = by + lift;
        for (int i = 0; i < count; i++) {
            double angle = start + i * Math.PI * 2 / Math.max(1, count) + (random.nextDouble() - .5) * .7;
            double reach = r.reach().roll(random);
            int high = y0 + random.nextInt(Math.max(1, Math.min(3, trunk.size())));
            double x = cx + .5, z = cz + .5, dx = Math.cos(angle), dz = Math.sin(angle);
            int steps = Math.max(2, (int) Math.round(reach));
            int[] prev = null;
            for (int k = 1; k <= steps; k++) {
                double t = k / (double) steps;
                int px = (int) Math.floor(x + dx * (width / 2.0 + reach * t)), pz = (int) Math.floor(z + dz * (width / 2.0 + reach * t));
                int g = ground.top(px, pz);
                int floor = g == Integer.MIN_VALUE ? by : g + 1;
                // up and out first, then down to the floor (an arch)
                int py = (int) Math.round(high + 1.2 * Math.sin(Math.PI * t * .6) - (high - floor) * Math.pow(t, 1.6));
                py = Math.max(floor, py);
                if (prev != null) for (int fill = prev[1] - 1; fill > py; fill--) root(prev[0], fill, prev[2]);
                if (!root(px, py, pz)) break;
                prev = new int[] {px, py, pz};
            }
            // the arch ends in the ground: roots down to the floor
            if (prev != null) {
                int g = ground.top(prev[0], prev[2]);
                int floor = g == Integer.MIN_VALUE ? by : g + 1;
                for (int fill = prev[1] - 1; fill >= floor; fill--) root(prev[0], fill, prev[2]);
            }
        }
    }

    private boolean root(int x, int y, int z) {
        if (!inside(x, y, z) || wood >= form.limits().maxLogs() || !space.wood(x, y, z)) return false;
        BlockPlan.Cell old = plan.cells.get(new StructureKey(x, y, z).pos());
        if (old != null && (old.wood() || old.kind() == BlockPlan.Kind.ROOT)) return true;
        plan.solid(x, y, z, BlockPlan.Cell.ROOT);
        wood++;
        return true;
    }

    // ------------------------------------------------------------------------------------------------ crown

    private List<int[]> anchors(Anchor anchor) {
        return switch (anchor) {
            case TOP -> List.of(topAt);
            case BRANCHES -> branchEnds;
            case FORKS -> forkEnds.isEmpty() ? List.of(topAt) : forkEnds;
            case TRUNK -> List.of(topAt);
        };
    }

    private void crown(Crown piece) {
        if (piece.width() != 0 && piece.width() != width) return;
        sparse = piece.sparse();
        try {
            if (piece.shape() == TreeForm.Shape.TIERS) { tiers(piece); return; }
            List<int[]> anchors = anchors(piece.anchor());
            if (piece.anchor() == Anchor.TRUNK && !trunk.isEmpty()) {
                // anchor trunk on a shape other than tiers: on the trunk at "from" of its height
                int layer = Math.max(0, Math.min(trunk.size() - 1, (int) Math.round(piece.from().roll(random) * (trunk.size() - 1))));
                anchors = List.of(trunk.get(layer));
            }
            for (int[] a : anchors) {
                TreeForm.Range radius = width > 1 && piece.radiusWide() != null ? piece.radiusWide() : piece.radius();
                double r = radius.roll(random);
                int h = Math.max(1, piece.height().rollInt(random));
                boolean onTrunk = a == topAt || trunk.contains(a);
                double ax = a[0] + (width > 1 && onTrunk ? .5 : 0), az = a[2] + (width > 1 && onTrunk ? .5 : 0);
                int ay = a[1] + piece.offset().rollInt(random);
                double taper = piece.taper();
                switch (piece.shape()) {
                    case BLOB -> blob(ax, ay, az, r, h, piece.ragged());
                    case WEEPING -> { blob(ax, ay, az, r, h, piece.ragged()); weep(ax, ay, az, r, h, piece); }
                    case DISC -> { for (int k = 0; k < h; k++) disc(ax, ay + k, az, Math.max(.6, r - k * (taper < 0 ? .9 : taper)), piece.ragged()); }
                    case UMBRELLA, PADS -> {
                        for (int k = 0; k < h; k++) disc(ax, ay + k, az, Math.max(.6, r - k * (taper < 0 ? 1.3 : taper)), k == 0 ? piece.ragged() : piece.ragged() * .7);
                    }
                    case CONE -> { for (int k = 0; k < h; k++) disc(ax, ay + k, az, Math.max(.6, r * (1 - k / (double) h)), piece.ragged()); }
                    case DOME -> dome(ax, ay, az, r, h, piece.ragged());
                    case HAT -> hat(ax, ay, az, r, h, piece.ragged(), taper < 0 ? 1 : taper);
                    case DIAMOND -> diamond(ax, ay, az, r, h, piece.ragged());
                    default -> { }
                }
            }
        } finally {
            sparse = 0;
        }
    }

    /**
     * A huge-mushroom dome: a closed top one block above {@code ay} (radius {@code r} less one) and a wall ring of radius
     * {@code r} from the top down {@code h} layers; the square corners stay open as on a vanilla cap.
     */
    private void dome(double ax, int ay, double az, double r, int h, double ragged) {
        int top = ay + 1;
        // a rounded top: the closed disc, then a ring a little narrower than the walls, then the walls
        disc(ax, top, az, Math.max(.6, r - 1.1), 0);
        ring(ax, top - 1, az, r - .35, 0);
        for (int k = 2; k <= h; k++) ring(ax, top - k, az, r, k == h ? ragged : ragged * .3);
    }

    /**
     * A crown that is a rhombus seen from above (|dx| + |dz| within the radius) and narrows to points at its top and
     * bottom: widest a little below the middle, {@code h} layers centred on {@code ay}.
     */
    private void diamond(double ax, int ay, double az, double r, int h, double ragged) {
        int low = ay - h / 2, high = low + h - 1;
        double mid = low + (h - 1) * .42;
        for (int y = low; y <= high; y++) {
            double share = y <= mid ? (y - low + 1) / (mid - low + 1) : (high - y + 1) / (high - mid + 1);
            double rr = Math.max(.5, r * Math.min(1, share));
            int reach = (int) Math.ceil(rr) + 1;
            for (int dx = -reach; dx <= reach; dx++) for (int dz = -reach; dz <= reach; dz++) {
                int x = (int) Math.floor(ax) + dx, z = (int) Math.floor(az) + dz;
                double d = Math.abs(x - ax) + Math.abs(z - az);
                if (d > rr + .3) continue;
                if (d > rr - .9 && random.nextDouble() < ragged) continue;
                leaf(x, y, z);
            }
        }
    }

    /** The outer ring of a disc (one cell wide). */
    private void ring(double ax, int y, double az, double r, double ragged) {
        int reach = (int) Math.ceil(r) + 1;
        for (int dx = -reach; dx <= reach; dx++) for (int dz = -reach; dz <= reach; dz++) {
            int x = (int) Math.floor(ax) + dx, z = (int) Math.floor(az) + dz;
            double d = Math.hypot(x - ax, z - az);
            if (d > r + .35 || d <= r - .75) continue;
            if (random.nextDouble() < ragged) continue;
            leaf(x, y, z);
        }
    }

    /**
     * A fungus hat: filled on top ({@code ay} and the layer below), then a shell widening by {@code spread} per layer
     * down to radius {@code r}, {@code h} layers in all; the lowest layer frays ({@code ragged}).
     */
    private void hat(double ax, int ay, double az, double r, int h, double ragged, double spread) {
        for (int k = 0; k < h; k++) {
            double rk = Math.min(r, 1.2 + k * spread);
            int y = ay - k;
            if (k <= 1) disc(ax, y, az, rk, k == 0 ? ragged * .5 : 0);
            else {
                ring(ax, y, az, rk, k == h - 1 ? ragged : 0);
                // a second, inner ring keeps the shell closed where it widens fast
                if (rk - Math.min(r, 1.2 + (k - 1) * spread) > .6) ring(ax, y, az, rk - 1, 0);
            }
        }
    }

    private void blob(double ax, int ay, double az, double r, int h, double ragged) {
        double hr = Math.max(.6, h / 2.0);
        int reach = (int) Math.ceil(r) + 1, up = (int) Math.ceil(hr) + 1;
        for (int dy = -up; dy <= up; dy++) for (int dx = -reach; dx <= reach; dx++) for (int dz = -reach; dz <= reach; dz++) {
            double x = Math.floor(ax) + dx, z = Math.floor(az) + dz;
            double ox = x + .5 - (ax + .5), oz = z + .5 - (az + .5), oy = dy;
            double q = (ox * ox + oz * oz) / (r * r) + (oy * oy) / (hr * hr);
            if (q > 1.08) continue;
            if (q > .62 && random.nextDouble() < ragged) continue;
            leaf((int) x, ay + dy, (int) z);
        }
    }

    private void disc(double ax, int y, double az, double r, double ragged) {
        int reach = (int) Math.ceil(r) + 1;
        for (int dx = -reach; dx <= reach; dx++) for (int dz = -reach; dz <= reach; dz++) {
            int x = (int) Math.floor(ax) + dx, z = (int) Math.floor(az) + dz;
            double ox = x - ax, oz = z - az;
            double d = Math.sqrt(ox * ox + oz * oz);
            if (d > r + .35) continue;
            if (d > r - .8 && random.nextDouble() < ragged) continue;
            leaf(x, y, z);
        }
    }

    /** Leaf strands hanging from the lower rim of a blob (willow-like, cherry curtains). */
    private void weep(double ax, int ay, double az, double r, int h, Crown piece) {
        int strands = (int) Math.round(r * 3);
        int low = ay - (int) Math.ceil(h / 2.0) + 1;
        for (int i = 0; i < strands; i++) {
            double a = random.nextDouble() * Math.PI * 2, d = r * (.75 + random.nextDouble() * .3);
            int x = (int) Math.floor(ax + Math.cos(a) * d), z = (int) Math.floor(az + Math.sin(a) * d);
            int len = piece.hang().rollInt(random);
            for (int k = 0; k < len; k++) leaf(x, low - k, z);
        }
    }

    /** Whorls down the trunk (spruce): from {@code from} to {@code to} of the height, wider toward the bottom. */
    private void tiers(Crown piece) {
        if (trunk.isEmpty()) return;
        int lowY = trunk.getFirst()[1] + (int) Math.round(piece.from().roll(random) * trunkHeight);
        int highY = Math.min(top + 2, trunk.getFirst()[1] + (int) Math.round(piece.to().roll(random) * trunkHeight));
        double rMax = width > 1 && piece.radiusWide() != null ? piece.radiusWide().roll(random) : piece.radius().roll(random) + (width > 1 ? 1.2 : 0);
        int spacing = Math.max(1, piece.spacing().rollInt(random));
        double ax = topAt[0] + (width > 1 ? .5 : 0), az = topAt[2] + (width > 1 ? .5 : 0);
        // the tip: a leaf or two above the last log
        leaf(topAt[0], top + 1, topAt[2]);
        if (width == 1 && random.nextBoolean()) leaf(topAt[0], top + 2, topAt[2]);
        int rows = Math.max(1, highY - lowY + 1);
        for (int y = highY; y >= lowY; y--) {
            double share = rows <= 1 ? 1 : (highY - y) / (double) (rows - 1);
            int[] column = columnAt(y);
            double x = column == null ? ax : column[0] + (width > 1 ? .5 : 0), z = column == null ? az : column[2] + (width > 1 ? .5 : 0);
            boolean whorl = (highY - y) % spacing == 0;
            double r = Math.max(width > 1 ? 1.5 : 1, 1 + share * (rMax - 1)) - (whorl ? 0 : 1);
            disc(x, y, z, Math.max(width > 1 ? 1.5 : .9, r + (width > 1 ? .5 : 0)), whorl ? piece.ragged() : 0);
        }
    }

    private int[] columnAt(int y) {
        for (int[] t : trunk) if (t[1] == y) return t;
        return null;
    }

    // ------------------------------------------------------------------------------------------------ extras

    private void extras() {
        TreeForm.Extras e = form.extras();
        if (e.trunkVines() > 0) {
            for (int[] t : trunk) for (BlockFace face : BlockPlan.SIDES) {
                if (random.nextDouble() >= e.trunkVines()) continue;
                int x = t[0] + (face.getModX() > 0 ? width : face.getModX()), z = t[2] + (face.getModZ() > 0 ? width : face.getModZ());
                plan.vine(x, t[1], z, face.getOppositeFace());
            }
        }
        if (e.crownVines() > 0 || e.hanging() > 0) {
            List<int[]> under = new ArrayList<>();
            for (var cell : plan.cells.entrySet()) {
                var p = cell.getKey();
                if (cell.getValue().crown() && !plan.cells.containsKey(p.add(0, -1, 0))) under.add(new int[] {p.x(), p.y(), p.z()});
            }
            for (int[] u : under) {
                if (e.hanging() > 0 && random.nextDouble() < e.hanging()) {
                    int len = e.hangingLength().rollInt(random);
                    for (int k = 1; k <= len && inside(u[0], u[1] - k, u[2]); k++) plan.extra(u[0], u[1] - k, u[2], BlockPlan.Cell.HANG);
                    continue;
                }
                if (e.crownVines() > 0 && random.nextDouble() < e.crownVines()) {
                    BlockFace side = BlockPlan.SIDES[random.nextInt(4)];
                    int x = u[0] + side.getModX(), z = u[2] + side.getModZ();
                    if (plan.cells.containsKey(new StructureKey(x, u[1], z).pos())) continue;
                    int len = 1 + random.nextInt(3);
                    for (int k = 0; k < len; k++) plan.vine(x, u[1] - k, z, side.getOppositeFace());
                }
            }
        }
        if (e.lights() > 0) {
            // shroomlights: cap cells on the underside of the hat (a cap above, open below), as vanilla hides them there
            for (var cell : List.copyOf(plan.cells.entrySet())) {
                var p = cell.getKey();
                if (cell.getValue().kind() != BlockPlan.Kind.CAP || plan.cells.containsKey(p.add(0, -1, 0))) continue;
                BlockPlan.Cell above = plan.cells.get(p.add(0, 1, 0));
                if (above != null && above.crown() && random.nextDouble() < e.lights()) plan.cells.put(p, BlockPlan.Cell.LIGHT);
            }
        }
        if (e.rising() > 0) {
            // twisting vines standing on the hat's top
            for (var cell : List.copyOf(plan.cells.entrySet())) {
                var p = cell.getKey();
                if (!cell.getValue().crown() || plan.cells.containsKey(p.add(0, 1, 0)) || random.nextDouble() >= e.rising()) continue;
                int len = e.risingLength().rollInt(random);
                for (int k = 1; k <= len && inside(p.x(), p.y() + k, p.z()); k++) plan.extra(p.x(), p.y() + k, p.z(), BlockPlan.Cell.RISE);
            }
        }
        if (e.beeNest() > 0 && random.nextDouble() < e.beeNest() && trunk.size() > 3) {
            int[] t = trunk.get(Math.max(1, trunk.size() / 2 - 1));
            BlockFace face = BlockPlan.SIDES[random.nextInt(4)];
            plan.extra(t[0] + (face.getModX() > 0 ? width : face.getModX()), t[1], t[2] + (face.getModZ() > 0 ? width : face.getModZ()),
                    new BlockPlan.Cell(BlockPlan.Kind.BEE_NEST, null, face, 0));
        }
    }
}
