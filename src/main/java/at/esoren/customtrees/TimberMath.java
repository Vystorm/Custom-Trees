package at.esoren.customtrees;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Geometry of a falling tree: the fall direction from the player's view, the rotation of the tree around its stump,
 * where an obstacle stops the fall, the keyframes the client interpolates between, and the display plan (which blocks
 * are shown, merged or left out) for trees with more blocks than displays.
 */
final class TimberMath {
    private TimberMath() {}

    /** Horizontal unit vector (x, z) the player looks at; Minecraft yaw 0 = south (+z), 90 = west (-x). */
    static double[] direction(float yaw) {
        double radians = Math.toRadians(yaw);
        return new double[] {-Math.sin(radians), Math.cos(radians)};
    }

    /**
     * Fall direction: away from the player, i.e. from the player towards the trunk ("forward"). When the player
     * stands (almost) inside the trunk column, the view direction decides.
     */
    static double[] fallDirection(double playerX, double playerZ, float yaw, double pivotX, double pivotZ) {
        double dx = pivotX - playerX, dz = pivotZ - playerZ, length = Math.sqrt(dx * dx + dz * dz);
        if (length < 0.75) return direction(yaw);
        double[] view = direction(yaw);
        // Mostly away from the player, bent a little towards where they look.
        double x = dx / length * 0.75 + view[0] * 0.25, z = dz / length * 0.75 + view[1] * 0.25;
        double norm = Math.sqrt(x * x + z * z);
        return norm < 1e-6 ? view : new double[] {x / norm, z / norm};
    }

    /** Rotation axis (horizontal, through the pivot) that tips "up" towards the direction: up × direction. */
    static double[] axis(double[] direction) {
        return new double[] {direction[1], 0, -direction[0]};
    }

    /** Rodrigues rotation of a vector around a unit axis by {@code angle} radians. */
    static double[] rotate(double[] v, double[] k, double angle) {
        double cos = Math.cos(angle), sin = Math.sin(angle);
        double dot = k[0] * v[0] + k[1] * v[1] + k[2] * v[2];
        double cx = k[1] * v[2] - k[2] * v[1], cy = k[2] * v[0] - k[0] * v[2], cz = k[0] * v[1] - k[1] * v[0];
        return new double[] {
                v[0] * cos + cx * sin + k[0] * dot * (1 - cos),
                v[1] * cos + cy * sin + k[1] * dot * (1 - cos),
                v[2] * cos + cz * sin + k[2] * dot * (1 - cos)};
    }

    /** Quaternion (x, y, z, w) for a rotation around a unit axis. */
    static float[] quaternion(double[] k, double angle) {
        double half = angle / 2, sin = Math.sin(half);
        return new float[] {(float) (k[0] * sin), (float) (k[1] * sin), (float) (k[2] * sin), (float) Math.cos(half)};
    }

    /** Blocked world positions; the tree's own blocks must not count. */
    interface Blocked {
        boolean at(int x, int y, int z);
    }

    /**
     * The largest fall angle (degrees, 0..maxDegrees in {@code step} steps) before a sample point of the tree would
     * move into a blocked block. Points are block centres relative to the pivot; points close to the pivot are ignored
     * (the stump touches the ground anyway).
     */
    static double stopAngle(List<double[]> points, double[] pivot, double[] axis, double maxDegrees, double step, Blocked blocked) {
        double free = 0;
        for (double degrees = step; degrees <= maxDegrees + 1e-9; degrees += step) {
            double radians = Math.toRadians(degrees);
            for (double[] point : points) {
                if (point[0] * point[0] + point[1] * point[1] + point[2] * point[2] < 2.25) continue;
                double[] moved = rotate(point, axis, radians);
                int x = (int) Math.floor(pivot[0] + moved[0]), y = (int) Math.floor(pivot[1] + moved[1]),
                        z = (int) Math.floor(pivot[2] + moved[2]);
                if (blocked.at(x, y, z)) return free;
            }
            free = degrees;
        }
        return free;
    }

    /**
     * Shape of the fall: angle = final · (t/T)^CURVE. 2.6 follows a rigid trunk that tips over from a slight lean of
     * about 10° (θ'' ∝ sin θ, integrated numerically): it hangs for a moment, then comes down ever faster
     * (after half the time 15° of 90°, the last tenth of the time covers a quarter of the arc). Before 1.50.0 it was 2.
     */
    static final double CURVE = 2.6;
    /** Tree height (blocks above the cut) at which a full fall takes exactly {@code fall.duration-ticks}. */
    static final double REFERENCE_HEIGHT = 12;
    /** Height factor bounds: small trees are not much quicker, giants not endlessly slow. */
    static final double MIN_HEIGHT_FACTOR = 0.8, MAX_HEIGHT_FACTOR = 1.4;

    /**
     * Ticks of a full 90° fall for a tree {@code height} blocks tall: {@code baseTicks} at {@link #REFERENCE_HEIGHT},
     * scaled with the square root of the height (a longer trunk swings slower), kept within 0.8x..1.4x.
     */
    static int fullFallTicks(int baseTicks, double height) {
        double factor = Math.clamp(Math.sqrt(Math.max(1, height) / REFERENCE_HEIGHT), MIN_HEIGHT_FACTOR, MAX_HEIGHT_FACTOR);
        return Math.max(4, (int) Math.round(baseTicks * factor));
    }

    /**
     * Fall time in ticks: a full 90° fall takes {@code fullTicks}; an arc stopped early by an obstacle takes the time
     * the same curve needs to reach that angle.
     */
    static int fallTicks(double degrees, int fullTicks) {
        if (degrees <= 0) return 1;
        return Math.max(4, (int) Math.round(fullTicks * Math.pow(Math.min(degrees, 90) / 90.0, 1 / CURVE)));
    }

    /** Angle after {@code tick} of {@code total} ticks: slow start, accelerating to the impact ((t/T)^CURVE). */
    static double angleAt(int tick, int total, double finalDegrees) {
        if (total <= 0) return finalDegrees;
        double t = Math.clamp(tick / (double) total, 0, 1);
        return finalDegrees * Math.pow(t, CURVE);
    }

    /** Largest angle error (degrees) a keyframed fall may show against the eased curve at any tick. */
    static final double KEYFRAME_ERROR_DEGREES = 2.0;
    /**
     * Largest sag (blocks) of the tree's farthest block between two keyframes: the client moves a display in a straight
     * line between two keyframes (chord) while it turns it, so the segment angle is kept small enough.
     */
    static final double KEYFRAME_SAG_BLOCKS = 0.3;

    /** Largest angle of one keyframe segment so a point {@code radius} blocks from the pivot sags at most {@code sag}. */
    static double maxSegmentDegrees(double radius, double sag) {
        if (radius <= sag * 2) return 90;
        return Math.toDegrees(2 * Math.acos(1 - sag / radius));
    }

    /**
     * Keyframe ticks of a fall of {@code total} ticks: 0 = k0 &lt; k1 &lt; ... &lt; kn = total. At k(i) every display gets the
     * angle of k(i+1) with an interpolation of k(i+1)-k(i) ticks and the client turns it smoothly; the server touches
     * the displays only n times instead of every second tick. Segments are as long as possible while the straight
     * angle interpolation stays within {@code maxError} degrees of the eased curve ({@link #angleAt}) at every tick and
     * a segment turns by at most {@code maxSegment} degrees.
     */
    static int[] keyframes(int total, double finalDegrees, double maxError, double maxSegment) {
        if (total <= 1 || finalDegrees <= 0) return new int[] {0, Math.max(1, total)};
        List<Integer> frames = new ArrayList<>();
        frames.add(0);
        int start = 0;
        while (start < total) {
            int best = start + 1;
            for (int end = start + 2; end <= total; end++) {
                if (!segmentFits(start, end, total, finalDegrees, maxError, maxSegment)) break;
                best = end;
            }
            frames.add(best);
            start = best;
        }
        int[] out = new int[frames.size()];
        for (int i = 0; i < out.length; i++) out[i] = frames.get(i);
        return out;
    }

    private static boolean segmentFits(int start, int end, int total, double finalDegrees, double maxError, double maxSegment) {
        double a = angleAt(start, total, finalDegrees), b = angleAt(end, total, finalDegrees);
        if (b - a > maxSegment + 1e-9) return false;
        // Half ticks too: the client draws between ticks.
        for (int h = 2 * start + 1; h < 2 * end; h++) {
            double t = h / 2.0;
            double straight = a + (b - a) * (t - start) / (end - start);
            double eased = finalDegrees * Math.pow(Math.clamp(t / total, 0, 1), CURVE);
            if (Math.abs(straight - eased) > maxError + 1e-9) return false;
        }
        return true;
    }

    /** Angle the client shows at tick {@code t} (may be fractional) when it interpolates straight between keyframes. */
    static double keyframedAngle(int[] frames, double t, int total, double finalDegrees) {
        if (t <= 0) return 0;
        for (int i = 1; i < frames.length; i++) {
            if (t <= frames[i]) {
                double a = angleAt(frames[i - 1], total, finalDegrees), b = angleAt(frames[i], total, finalDegrees);
                return a + (b - a) * (t - frames[i - 1]) / (frames[i] - frames[i - 1]);
            }
        }
        return finalDegrees;
    }

    /**
     * One display of the new display plan: a cube of {@code size} blocks at the block offset (x, y, z), showing block
     * {@code source}; {@code covers} are the indices of exactly the blocks the cube stands for (all present, same look).
     */
    record Piece(int x, int y, int z, int size, int source, int[] covers) {}

    /** Neighbour offsets of a block's six faces. */
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /**
     * Displays for a falling tree within {@code budget}. Each block is (x, y, z, part, look): part 0 = log, 1 = crown,
     * 2 = attachment; blocks with the same look render the same. Rules, in this order, applied only as far as needed:
     * <ol>
     * <li>a block whose six neighbours all belong to the tree is never seen from outside and gets no display;</li>
     * <li>full 2x2x2 cubes (then 4x4x4) of one look, crown first, then logs, become one display scaled to that size
     * (the texture is shown 2x/4x bigger);</li>
     * <li>still over budget: attachments (vines, cocoa) are left out first, then crown displays are thinned evenly,
     * last logs.</li>
     * </ol>
     * A piece never stands for a block that is not there, and no block is covered twice. Blocks without a piece are
     * still removed and dropped as usual; they are just not shown while the tree falls.
     */
    static List<Piece> pieces(List<int[]> blocks, int budget) {
        int n = blocks.size();
        if (n == 0) return List.of();
        Map<Long, Integer> at = new HashMap<>(n * 2);
        for (int i = 0; i < n; i++) at.put(TimberScanner.pack(blocks.get(i)[0], blocks.get(i)[1], blocks.get(i)[2]), i);
        boolean[] hidden = new boolean[n];
        int visible = 0;
        for (int i = 0; i < n; i++) {
            int[] b = blocks.get(i);
            boolean enclosed = true;
            for (int[] f : FACES) if (!at.containsKey(TimberScanner.pack(b[0] + f[0], b[1] + f[1], b[2] + f[2]))) { enclosed = false; break; }
            hidden[i] = enclosed;
            if (!enclosed) visible++;
        }
        int[] owner = new int[n];
        java.util.Arrays.fill(owner, -1);
        List<Piece> cubes = new ArrayList<>();
        int count = visible;
        if (count > budget) {
            for (int size : new int[] {2, 4}) {
                for (int part : new int[] {1, 0}) {
                    if (count <= budget) break;
                    count = mergeCubes(blocks, at, hidden, owner, cubes, size, part, count, budget);
                }
            }
        }
        List<Piece> pieces = new ArrayList<>();
        for (Piece cube : cubes) if (cube != null) pieces.add(cube);
        List<Piece> singles = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (hidden[i] || owner[i] >= 0) continue;
            int[] b = blocks.get(i);
            singles.add(new Piece(b[0], b[1], b[2], 1, i, new int[] {i}));
        }
        pieces.addAll(singles);
        if (pieces.size() <= budget) return pieces;
        return thin(pieces, blocks, budget);
    }

    /** Merges full cubes of one look of {@code part}; returns the new display count. */
    private static int mergeCubes(List<int[]> blocks, Map<Long, Integer> at, boolean[] hidden, int[] owner, List<Piece> cubes,
            int size, int part, int count, int budget) {
        Set<Long> tried = new java.util.HashSet<>();
        for (int i = 0; i < blocks.size() && count > budget; i++) {
            int[] b = blocks.get(i);
            if (b[3] != part || owner[i] >= 0) continue;
            int cx = Math.floorDiv(b[0], size) * size, cy = Math.floorDiv(b[1], size) * size, cz = Math.floorDiv(b[2], size) * size;
            if (!tried.add(TimberScanner.pack(cx, cy, cz))) continue;
            int[] cover = new int[size * size * size];
            int k = 0, shown = 0;
            boolean full = true;
            for (int dx = 0; dx < size && full; dx++) for (int dy = 0; dy < size && full; dy++) for (int dz = 0; dz < size && full; dz++) {
                Integer j = at.get(TimberScanner.pack(cx + dx, cy + dy, cz + dz));
                if (j == null || blocks.get(j)[3] != part || blocks.get(j)[4] != b[4]) { full = false; break; }
                // A block already inside a smaller cube: the bigger cube takes that cube over.
                cover[k++] = j;
                if (!hidden[j] && owner[j] < 0) shown++;
            }
            if (!full) continue;
            // Displays this cube replaces: visible singles plus smaller cubes inside it.
            Set<Integer> absorbed = new java.util.HashSet<>();
            for (int j : cover) if (owner[j] >= 0) absorbed.add(owner[j]);
            int saved = shown + absorbed.size() - 1;
            if (saved <= 0) continue;
            for (int c : absorbed) cubes.set(c, null);
            int id = cubes.size();
            cubes.add(new Piece(cx, cy, cz, size, i, cover));
            for (int j : cover) owner[j] = id;
            count -= saved;
        }
        return count;
    }

    /** Over budget after merging: attachments go first, then crown pieces are thinned evenly, then logs. */
    private static List<Piece> thin(List<Piece> pieces, List<int[]> blocks, int budget) {
        List<Piece> logs = new ArrayList<>(), crown = new ArrayList<>(), attachments = new ArrayList<>();
        for (Piece p : pieces) {
            int part = blocks.get(p.source())[3];
            (part == 0 ? logs : part == 1 ? crown : attachments).add(p);
        }
        List<Piece> kept = new ArrayList<>(budget);
        int room = budget;
        List<Piece> keptLogs = sample(logs, Math.min(logs.size(), room));
        kept.addAll(keptLogs);
        room -= keptLogs.size();
        List<Piece> keptCrown = sample(crown, Math.max(0, Math.min(crown.size(), room)));
        kept.addAll(keptCrown);
        room -= keptCrown.size();
        if (room > 0) kept.addAll(sample(attachments, Math.min(attachments.size(), room)));
        return kept;
    }

    /** Animated-fall units of a tree: 1 per started 100 displays it may show (an ordinary tree is 1). */
    static int fallUnits(int blocks, int maxDisplays) {
        return Math.max(1, (int) Math.ceil(Math.min(Math.max(1, blocks), maxDisplays) / 100.0));
    }

    /** Evenly spread sample of at most {@code max} entries (keeps the first and spreads the rest). */
    static <T> List<T> sample(List<T> values, int max) {
        if (values.size() <= max) return values;
        List<T> sample = new ArrayList<>(max);
        double step = values.size() / (double) max;
        for (int i = 0; i < max; i++) sample.add(values.get((int) (i * step)));
        return sample;
    }

    /** Groups packed positions by their {@code cell}×{@code cell} column (drop spots of a straight-down fell). */
    static Map<Long, List<Long>> columns(List<Long> positions, int cell) {
        Map<Long, List<Long>> columns = new HashMap<>();
        for (long p : positions) {
            long key = TimberScanner.pack(Math.floorDiv(TimberScanner.x(p), cell), 0, Math.floorDiv(TimberScanner.z(p), cell));
            columns.computeIfAbsent(key, ignored -> new ArrayList<>()).add(p);
        }
        return columns;
    }
}
