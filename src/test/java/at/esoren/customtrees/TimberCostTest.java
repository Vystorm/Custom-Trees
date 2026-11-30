package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/** 1.50.0 timber cost: keyframed falls, the display plan for big trees, fall units and the new settings. */
class TimberCostTest {
    private static final UUID WORLD = UUID.randomUUID();

    // ---- keyframes ----

    @Test void keyframesFollowTheEasedCurveAtEveryHalfTick() {
        for (int total : new int[] {4, 20, 56, 70, 98, 140, 280}) {
            for (double finalDegrees : new double[] {90, 60, 25}) {
                for (double radius : new double[] {3, 12, 30, 60}) {
                    double maxSegment = TimberMath.maxSegmentDegrees(radius, TimberMath.KEYFRAME_SAG_BLOCKS);
                    int[] frames = TimberMath.keyframes(total, finalDegrees, TimberMath.KEYFRAME_ERROR_DEGREES, maxSegment);
                    assertEquals(0, frames[0]);
                    assertEquals(total, frames[frames.length - 1]);
                    for (int i = 1; i < frames.length; i++) {
                        assertTrue(frames[i] > frames[i - 1], "strictly increasing");
                        double turn = TimberMath.angleAt(frames[i], total, finalDegrees) - TimberMath.angleAt(frames[i - 1], total, finalDegrees);
                        // a single tick may turn more than the segment limit; then it is a one-tick segment
                        assertTrue(turn <= maxSegment + 1e-9 || frames[i] - frames[i - 1] == 1, "segment " + turn + " > " + maxSegment);
                    }
                    for (int h = 0; h <= 2 * total; h++) {
                        double t = h / 2.0;
                        // inside a one-tick segment nothing finer can be sent (1.50.0 before: two-tick steps everywhere)
                        if (insideOneTickSegment(frames, t)) continue;
                        double eased = finalDegrees * Math.pow(t / total, TimberMath.CURVE);
                        assertEquals(eased, TimberMath.keyframedAngle(frames, t, total, finalDegrees), TimberMath.KEYFRAME_ERROR_DEGREES + 1e-6,
                                "total " + total + " t " + t);
                    }
                }
            }
        }
    }

    private static boolean insideOneTickSegment(int[] frames, double t) {
        for (int i = 1; i < frames.length; i++) if (t > frames[i - 1] && t < frames[i]) return frames[i] - frames[i - 1] == 1;
        return false;
    }

    @Test void keyframesCutDisplayUpdatesByAnOrderOfMagnitude() {
        // The 30-block spruce of the measurements: 85-tick fall, crown up to ~30 blocks from the stump.
        int total = 85;
        int[] frames = TimberMath.keyframes(total, 90, TimberMath.KEYFRAME_ERROR_DEGREES,
                TimberMath.maxSegmentDegrees(31, TimberMath.KEYFRAME_SAG_BLOCKS));
        int before = total / 2 + 1;   // 1.50.0 candidate: one update every second tick
        assertTrue(frames.length - 1 <= before / 3, "keyframes " + (frames.length - 1) + " vs " + before);
        // The sag limit: the farthest block leaves the true arc by at most the sag between two keyframes.
        for (int i = 1; i < frames.length; i++) {
            double turn = Math.toRadians(TimberMath.angleAt(frames[i], total, 90) - TimberMath.angleAt(frames[i - 1], total, 90));
            if (frames[i] - frames[i - 1] > 1) assertTrue(31 * (1 - Math.cos(turn / 2)) <= TimberMath.KEYFRAME_SAG_BLOCKS + 1e-9);
        }
    }

    @Test void degenerateFallsStillEndOnTheLastTick() {
        assertArrayEquals(new int[] {0, 1}, TimberMath.keyframes(1, 90, 2, 15));
        assertArrayEquals(new int[] {0, 6}, TimberMath.keyframes(6, 0, 2, 15));
        assertEquals(90, TimberMath.maxSegmentDegrees(0.2, 0.3));
    }

    // ---- display plan ----

    /** A tree-like test shape: a 2x2 trunk of {@code height} and a round crown of radius {@code r}, some vines. */
    private static List<int[]> giant(int height, int r, long seed) {
        Random random = new Random(seed);
        Map<Long, int[]> blocks = new HashMap<>();
        for (int y = 0; y < height; y++) for (int x = 0; x < 2; x++) for (int z = 0; z < 2; z++)
            blocks.put(TimberScanner.pack(x, y, z), new int[] {x, y, z, 0, 1});
        int cy = height - 2;
        for (int x = -r; x <= r + 1; x++) for (int y = -r; y <= r; y++) for (int z = -r; z <= r + 1; z++) {
            if (x * x + y * y * 2 + z * z > r * r || random.nextInt(10) == 0) continue;
            blocks.putIfAbsent(TimberScanner.pack(x, cy + y, z), new int[] {x, cy + y, z, 1, 2});
        }
        for (int[] b : new ArrayList<>(blocks.values())) {
            if (b[3] != 1 || random.nextInt(6) != 0) continue;
            long below = TimberScanner.pack(b[0], b[1] - 1, b[2]);
            if (!blocks.containsKey(below)) blocks.put(below, new int[] {b[0], b[1] - 1, b[2], 2, 3});
        }
        return new ArrayList<>(blocks.values());
    }

    private static void assertExact(List<int[]> blocks, List<TimberMath.Piece> pieces) {
        Map<Long, Integer> at = new HashMap<>();
        for (int i = 0; i < blocks.size(); i++) at.put(TimberScanner.pack(blocks.get(i)[0], blocks.get(i)[1], blocks.get(i)[2]), i);
        Set<Integer> covered = new HashSet<>();
        for (TimberMath.Piece piece : pieces) {
            int[] source = blocks.get(piece.source());
            assertEquals(piece.size() * piece.size() * piece.size(), piece.covers().length, "a cube covers exactly its cells");
            for (int dx = 0; dx < piece.size(); dx++) for (int dy = 0; dy < piece.size(); dy++) for (int dz = 0; dz < piece.size(); dz++) {
                Integer j = at.get(TimberScanner.pack(piece.x() + dx, piece.y() + dy, piece.z() + dz));
                assertNotNull(j, "a piece never shows a block that is not there");
                assertEquals(source[4], blocks.get(j)[4], "a merged piece only covers blocks of its own look");
                assertEquals(source[3], blocks.get(j)[3], "and of its own part");
            }
            for (int i : piece.covers()) assertTrue(covered.add(i), "no block is covered twice");
        }
    }

    @Test void smallTreesKeepEveryVisibleBlock() {
        List<int[]> blocks = new ArrayList<>();
        for (int y = 0; y < 5; y++) blocks.add(new int[] {0, y, 0, 0, 1});
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) if (x != 0 || z != 0) blocks.add(new int[] {x, 4, z, 1, 2});
        List<TimberMath.Piece> pieces = TimberMath.pieces(blocks, 400);
        assertEquals(blocks.size(), pieces.size());
        assertTrue(pieces.stream().allMatch(p -> p.size() == 1));
        assertExact(blocks, pieces);
    }

    @Test void enclosedBlocksGetNoDisplay() {
        List<int[]> cube = new ArrayList<>();
        for (int x = 0; x < 3; x++) for (int y = 0; y < 3; y++) for (int z = 0; z < 3; z++) cube.add(new int[] {x, y, z, 1, 2});
        List<TimberMath.Piece> pieces = TimberMath.pieces(cube, 400);
        assertEquals(26, pieces.size(), "only the centre is enclosed");
        assertTrue(pieces.stream().noneMatch(p -> p.x() == 1 && p.y() == 1 && p.z() == 1));
        assertExact(cube, pieces);
    }

    @Test void giantsStayWithinBudgetAndExact() {
        for (long seed = 1; seed <= 6; seed++) {
            List<int[]> blocks = giant(30, 9, seed);
            assertTrue(blocks.size() > 1500, "test shape " + blocks.size());
            for (int budget : new int[] {2000, 400, 150, 40}) {
                List<TimberMath.Piece> pieces = TimberMath.pieces(blocks, budget);
                assertTrue(pieces.size() <= budget, "budget " + budget + " got " + pieces.size());
                assertExact(blocks, pieces);
                // the trunk stays visible as long as the budget holds it
                long logs = pieces.stream().filter(p -> blocks.get(p.source())[3] == 0).count();
                assertTrue(logs > 0);
            }
        }
    }

    @Test void mergingComesBeforeThinningAndVinesGoFirst() {
        List<int[]> blocks = giant(30, 9, 7);
        int visible = TimberMath.pieces(blocks, 100_000).size();
        List<TimberMath.Piece> merged = TimberMath.pieces(blocks, visible - 50);
        assertTrue(merged.stream().anyMatch(p -> p.size() > 1), "first rule over budget: merge cubes");
        long vinesAll = TimberMath.pieces(blocks, 100_000).stream().filter(p -> blocks.get(p.source())[3] == 2).count();
        List<TimberMath.Piece> tight = TimberMath.pieces(blocks, 60);
        long vinesTight = tight.stream().filter(p -> blocks.get(p.source())[3] == 2).count();
        assertTrue(vinesAll > 0 && vinesTight < vinesAll);
    }

    @Test void everyApprovedBlockIsRemovedExactlyOnce() {
        // The fell removes each piece's covers right after it, then every block no piece covers (hidden or thinned).
        List<int[]> blocks = giant(24, 7, 3);
        List<TimberMath.Piece> pieces = TimberMath.pieces(blocks, 120);
        boolean[] covered = new boolean[blocks.size()];
        List<Integer> removal = new ArrayList<>();
        for (TimberMath.Piece piece : pieces) for (int i : piece.covers()) if (!covered[i]) { covered[i] = true; removal.add(i); }
        for (int i = 0; i < covered.length; i++) if (!covered[i]) removal.add(i);
        assertEquals(blocks.size(), removal.size());
        assertEquals(blocks.size(), new HashSet<>(removal).size(), "no block removed (and dropped) twice");
    }

    // ---- units and settings ----

    @Test void bigTreesCostMoreFallUnits() {
        assertEquals(1, TimberMath.fallUnits(60, 400));
        assertEquals(1, TimberMath.fallUnits(100, 400));
        assertEquals(2, TimberMath.fallUnits(101, 400));
        assertEquals(4, TimberMath.fallUnits(4600, 400), "capped by the display budget");
        assertEquals(1, TimberMath.fallUnits(0, 400));
    }

    @Test void limitsCountUnitsAndAlwaysAdmitTheFirstTree() {
        TimberGuards.Limits limits = new TimberGuards.Limits();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        assertEquals(TimberGuards.Slot.GRANTED, limits.acquire(WORLD, a, 0, 6, 128, 4));   // a giant
        assertEquals(TimberGuards.Slot.GRANTED, limits.acquire(WORLD, a, 0, 6, 128, 1));
        assertEquals(TimberGuards.Slot.GRANTED, limits.acquire(WORLD, a, 0, 6, 128, 1));
        assertEquals(TimberGuards.Slot.PLAYER_FULL, limits.acquire(WORLD, a, 0, 6, 128, 1), "6 units used");
        assertEquals(6, limits.active(a));
        assertEquals(TimberGuards.Slot.GRANTED, limits.acquire(WORLD, b, 0, 2, 128, 20), "an empty limit admits one tree");
        assertEquals(TimberGuards.Slot.PLAYER_FULL, limits.acquire(WORLD, b, 0, 2, 128, 1));
        limits.release(WORLD, a, 4);
        assertEquals(2, limits.active(a));
        assertEquals(TimberGuards.Slot.GRANTED, limits.acquire(WORLD, a, 0, 6, 128, 4));
        assertEquals(TimberGuards.Slot.SERVER_FULL, limits.acquire(WORLD, UUID.randomUUID(), 0, 6, 27, 2), "server net counts units");
        limits.release(WORLD, b, 20);
        limits.release(WORLD, b, 20);
        assertEquals(0, limits.active(b), "never below zero");
    }

    @Test void newSettingsHaveDefaultsAndClamp() {
        TimberOptions d = TimberOptions.DEFAULTS;
        assertEquals(8000, d.maxFallBlocks());
        assertEquals(150, d.displaysPerTick());
        assertEquals(80, d.viewDistance());
        assertEquals(4, d.tickBudgetMillis());
        assertEquals(500, d.blocksPerTick());
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("timber.fall.max-tree-blocks", -5);
        yaml.set("timber.performance.displays-per-tick", 1);
        yaml.set("timber.fall.view-distance", 9999);
        yaml.set("timber.performance.max-ms-per-tick", 0);
        yaml.set("timber.performance.blocks-per-tick", 1500);
        TimberOptions o = TimberOptions.read(yaml);
        assertEquals(0, o.maxFallBlocks());
        assertEquals(16, o.displaysPerTick());
        assertEquals(256, o.viewDistance());
        assertEquals(1, o.tickBudgetMillis());
        assertEquals(500, o.blocksPerTick(), "the old default 1500 is read as the new one");
        assertEquals(d, TimberOptions.read(new YamlConfiguration()));
    }
}
