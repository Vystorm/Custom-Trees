package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import at.esoren.customtrees.TimberScanner.Cell;
import at.esoren.customtrees.TimberScanner.Verdict;
import java.util.*;
import org.bukkit.Axis;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

/**
 * A creaking heart in a pale oak trunk is part of the trunk for timber (1.49.0): before, the heart cut the trunk scan in
 * two and the part above it stayed in the air. Regrowth still finds the sapling square.
 */
class TimberHeartTest {
    static final Material PALE = Material.valueOf("PALE_OAK_LOG");
    static final Material HEART = Material.valueOf("CREAKING_HEART");
    static final TimberScanner.Limits LIMITS = new TimberScanner.Limits(10_000, 32, 64, 4, true);

    /** A pale oak of {@code width} with a crown and hearts placed by {@link TreeExtras} at 100 %. */
    static TimberScannerTest.World paleOak(int width, int height, long seed, List<StructurePos> heartsOut) {
        TreeExtrasTest.Plan plan = TreeExtrasTest.trunk(PALE, width, height);
        List<StructurePos> hearts = TreeExtras.hearts(plan, plan.positions(), TreeExtrasTest.square(width), 100, 0,
                new Random(seed), HEART);
        assertEquals(width, hearts.size());
        heartsOut.addAll(hearts);
        TimberScannerTest.World world = new TimberScannerTest.World();
        for (var entry : plan.blocks.entrySet()) {
            StructurePos p = entry.getKey();
            if (entry.getValue() == PALE) world.set(p.x(), p.y(), p.z(), new Cell(PALE, Axis.Y, false, 0, false));
        }
        for (StructurePos h : hearts) world.set(h.x(), h.y(), h.z(), new Cell(HEART, Axis.Y, false, 7, false));
        Material leaves = Material.valueOf("PALE_OAK_LEAVES");
        int top = 64 + height;
        for (int x = -3; x < width + 3; x++) for (int z = -3; z < width + 3; z++) for (int y = top - 2; y <= top + 1; y++) {
            if (x >= 0 && x < width && z >= 0 && z < width && y < top) continue;
            int dx = x < 0 ? -x : Math.max(0, x - width + 1), dz = z < 0 ? -z : Math.max(0, z - width + 1);
            int distance = Math.max(1, dx + dz + Math.max(0, y - top + 1));
            if (distance <= 5) world.set(x, y, z, new Cell(leaves, null, false, distance, false));
        }
        return world;
    }

    @Test void aHeartInASingleTrunkDoesNotCutTheTrunkInTwo() {
        for (long seed = 0; seed < 20; seed++) {
            List<StructurePos> hearts = new ArrayList<>();
            TimberScannerTest.World world = paleOak(1, 12, seed, hearts);
            StructurePos heart = hearts.getFirst();
            // Chopped below the heart and above it: the whole tree comes down, heart included.
            for (int chopY : new int[]{64, heart.y() + 1, 75}) {
                var result = TimberScanner.scan(world, 0, chopY, 0, TimberOptions.Trigger.FIRST_LOG, LIMITS);
                assertEquals(Verdict.TREE, result.verdict(), "chopped at " + chopY);
                assertEquals(64, result.cutY(), "felled from the foot");
                assertEquals(12, result.logs().size(), "eleven logs and the heart");
                assertTrue(result.logs().contains(TimberScanner.pack(heart.x(), heart.y(), heart.z())));
                for (int y = 64; y < 76; y++) assertTrue(result.logs().contains(TimberScanner.pack(0, y, 0)), "y " + y);
            }
        }
    }

    @Test void wideTrunksWithHeartsFallCompletelyAndRegrowOnTheirSquare() {
        for (int width : new int[]{2, 3, 5}) {
            List<StructurePos> hearts = new ArrayList<>();
            int height = 14 + width * 3;
            TimberScannerTest.World world = paleOak(width, height, 7, hearts);
            var result = TimberScanner.scan(world, 0, 64, 0, TimberOptions.Trigger.FIRST_LOG, LIMITS);
            assertEquals(Verdict.TREE, result.verdict());
            assertEquals(width * width * height, result.logs().size(), "every log and heart of the " + width + "x" + width);
            for (StructurePos h : hearts) assertTrue(result.logs().contains(TimberScanner.pack(h.x(), h.y(), h.z())));
            List<Long> spots = ForestRegrowth.spots(result.logs());
            assertEquals(width * width, spots.size(), "the sapling square");
            assertTrue(spots.stream().allMatch(p -> TimberScanner.y(p) == 64));
            if (width == 2) assertEquals(4, TimberReplant.spots(result.logs()).size());
        }
    }

    @Test void theFellingStepAcceptsTheHeartAsTrunk() {
        assertTrue(TimberBlocks.trunk("PALE_OAK", HEART));
        assertTrue(TimberBlocks.trunk("PALE_OAK", PALE));
        assertFalse(TimberBlocks.trunk("OAK", HEART), "only pale oak trunks carry hearts");
        assertFalse(TimberBlocks.trunk("PALE_OAK", Material.OAK_LOG));
        assertNull(TimberBlocks.family(HEART), "breaking the heart itself stays vanilla (it is no log)");
    }

    @Test void choppingAtTheHeartsHeightWithThePercentTriggerKeepsTheStump() {
        List<StructurePos> hearts = new ArrayList<>();
        TimberScannerTest.World world = paleOak(1, 12, 3, hearts);
        int cut = hearts.getFirst().y() + 1;
        var result = TimberScanner.scan(world, 0, cut, 0, TimberOptions.Trigger.PERCENT, LIMITS);
        assertEquals(Verdict.TREE, result.verdict());
        assertEquals(cut, result.cutY());
        assertFalse(result.logs().contains(TimberScanner.pack(0, cut - 1, 0)), "the heart below the cut stays with the stump");
    }
}
