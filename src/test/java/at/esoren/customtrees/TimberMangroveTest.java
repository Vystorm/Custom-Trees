package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import at.esoren.customtrees.TimberScanner.Cell;
import at.esoren.customtrees.TimberScanner.Verdict;
import at.esoren.customtrees.TimberScannerTest.World;
import java.util.HashSet;
import java.util.Set;
import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.junit.jupiter.api.Test;

/**
 * Mangrove fells (1.52.0). The causes found on a Purpur 26.3 swamp: every vanilla mangrove left its whole root cage
 * (MANGROVE_ROOTS counted only as ground), hanging propagules floated under the removed leaves, vines hanging below the
 * lowest log (which stands high on the roots) stayed, and the propagule was never replanted.
 */
class TimberMangroveTest {
    static final TimberScanner.Limits LIMITS = TimberScannerTest.LIMITS;
    static final Cell LOG = new Cell(Material.MANGROVE_LOG, Axis.Y, false, 0, false);
    static final Cell ROOT = Cell.of(Material.MANGROVE_ROOTS);

    /** Mud floor at y 63 and below; a mangrove at (x, z): roots from 64 to 66 (a cross of arches), trunk 67..67+h. */
    static World mangrove(World world, int x, int z, int height, int spread) {
        for (int y = -10; y <= 63; y++) for (int dx = -20; dx <= 20; dx++) for (int dz = -20; dz <= 20; dz++)
            world.cells.putIfAbsent(TimberScanner.pack(dx + x, y, dz + z), Cell.of(Material.MUD));
        for (int y = 64; y <= 66; y++) world.set(x, y, z, ROOT);
        for (int k = 1; k <= spread; k++) {
            int y = Math.max(64, 66 - k);
            world.set(x + k, y, z, ROOT).set(x - k, y, z, ROOT).set(x, y, z + k, ROOT).set(x, y, z - k, ROOT);
        }
        for (int y = 67; y < 67 + height; y++) world.set(x, y, z, LOG);
        int top = 67 + height - 1;
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = -1; dy <= 1; dy++) {
            if (dx == 0 && dz == 0 && dy <= 0) continue;
            int d = Math.abs(dx) + Math.abs(dz) + Math.max(0, dy);
            if (d > 4) continue;
            world.set(x + dx, top + dy, z + dz, new Cell(Material.MANGROVE_LEAVES, null, false, Math.max(1, d), false));
        }
        return world;
    }

    private static long p(int x, int y, int z) { return TimberScanner.pack(x, y, z); }

    @Test void theRootCageGoesWithTheTree() {
        World world = mangrove(new World(), 0, 0, 6, 3);
        var result = TimberScanner.scan(world, 0, 69, 0, TimberOptions.Trigger.FIRST_LOG, LIMITS);
        assertEquals(Verdict.TREE, result.verdict());
        assertEquals(67, result.cutY());
        Set<Long> taken = new HashSet<>(result.attachments());
        for (long q : world.cells.keySet()) {
            if (world.cells.get(q) == ROOT) assertTrue(taken.contains(q), "root left at " + TimberScanner.y(q));
        }
        // the mud below stays
        assertFalse(taken.contains(p(0, 63, 0)));
    }

    @Test void muddyRootsAreGroundAndStay() {
        World world = mangrove(new World(), 0, 0, 6, 2);
        world.set(0, 63, 0, Cell.of(Material.MUDDY_MANGROVE_ROOTS));
        var result = TimberScanner.scan(world, 0, 67, 0, TimberOptions.Trigger.FIRST_LOG, LIMITS);
        assertFalse(result.attachments().contains(p(0, 63, 0)));
        assertTrue(result.attachments().contains(p(0, 64, 0)));
    }

    @Test void interlockedRootsOfTheNeighbourStay() {
        // two mangroves 6 apart whose arches touch in the middle
        World world = mangrove(mangrove(new World(), 0, 0, 6, 3), 6, 0, 6, 3);
        var result = TimberScanner.scan(world, 0, 67, 0, TimberOptions.Trigger.FIRST_LOG, LIMITS);
        assertEquals(Verdict.TREE, result.verdict());
        Set<Long> taken = new HashSet<>(result.attachments());
        // the neighbour's own column and its near arches stay
        for (int y = 64; y <= 66; y++) assertFalse(taken.contains(p(6, y, 0)));
        assertFalse(taken.contains(p(5, 65, 0)));
        assertFalse(taken.contains(p(4, 64, 0)));
        // exactly in the middle: (3, 64, 0) is 3 from own wood (via 1,65 / 2,64) and 3 from the other: a tie stays
        assertFalse(taken.contains(p(3, 64, 0)));
        assertTrue(taken.contains(p(2, 64, 0)));
        assertTrue(taken.contains(p(-3, 64, 0)));
        // the neighbour's logs are untouched
        for (long q : result.logs()) assertTrue(TimberScanner.x(q) < 3);
    }

    @Test void hangingPropagulesAndVinesBelowTheCutGo() {
        World world = mangrove(new World(), 0, 0, 3, 2);
        // crown from 68 to 70; a leaf hanging low at the side at 66 with a propagule under it and a vine run to 64
        world.set(2, 67, 0, new Cell(Material.MANGROVE_LEAVES, null, false, 6, false));
        world.set(2, 66, 0, new Cell(Material.MANGROVE_LEAVES, null, false, 6, false));
        world.set(2, 65, 0, new Cell(Material.MANGROVE_PROPAGULE, null, false, 7, false, true));
        world.set(3, 66, 0, Cell.of(Material.VINE)).set(3, 65, 0, Cell.of(Material.VINE)).set(3, 64, 0, Cell.of(Material.VINE));
        world.set(-1, 67, 1, new Cell(Material.MANGROVE_LEAVES, null, false, 6, false));
        world.set(-1, 66, 1, new Cell(Material.MANGROVE_PROPAGULE, null, false, 7, false, true));
        // a planted (standing) propagule on the mud next to the roots is not part of the tree
        world.set(-4, 64, 4, new Cell(Material.MANGROVE_PROPAGULE, null, false, 7, false, false));
        var result = TimberScanner.scan(world, 0, 67, 0, TimberOptions.Trigger.FIRST_LOG, LIMITS);
        assertEquals(Verdict.TREE, result.verdict());
        assertTrue(result.attachments().contains(p(2, 65, 0)));
        assertTrue(result.attachments().contains(p(-1, 66, 1)));
        assertTrue(result.attachments().contains(p(3, 64, 0)), "vine below the cut");
        assertFalse(result.attachments().contains(p(-4, 64, 4)));
    }

    @Test void mossCarpetOnTheRootsGoesCarpetOnTheMudStays() {
        World world = mangrove(new World(), 0, 0, 5, 3);
        world.set(3, 64, 0, ROOT).set(3, 65, 0, Cell.of(Material.MOSS_CARPET));
        world.set(5, 64, 5, Cell.of(Material.MOSS_CARPET));
        var result = TimberScanner.scan(world, 0, 67, 0, TimberOptions.Trigger.FIRST_LOG, LIMITS);
        assertTrue(result.attachments().contains(p(3, 65, 0)));
        assertFalse(result.attachments().contains(p(5, 64, 5)));
    }

    @Test void aPercentCutAboveTheStumpKeepsTheRoots() {
        World world = mangrove(new World(), 0, 0, 8, 2);
        var result = TimberScanner.scan(world, 0, 71, 0, TimberOptions.Trigger.PERCENT, LIMITS);
        assertEquals(Verdict.TREE, result.verdict());
        for (long q : result.attachments()) assertNotEquals(Material.MANGROVE_ROOTS, world.at(TimberScanner.x(q), TimberScanner.y(q), TimberScanner.z(q)).type());
    }

    @Test void otherWoodKeepsNoRootsOfItsOwnWhenNoMangroveIsFelled() {
        // an oak beside mangrove roots: the oak fell takes no roots
        World world = mangrove(new World(), 0, 0, 5, 3);
        world.oak(8, 8, 5);
        var result = TimberScanner.scan(world, 8, 64, 8, TimberOptions.Trigger.FIRST_LOG, LIMITS);
        for (long q : result.attachments()) assertNotEquals(ROOT, world.cells.get(q));
    }

    @Test void twigsInsideACustomTreesCrownGoWithItAndHoldNoLeavesBack() {
        // a CustomTrees-grown tree (marked, persistent leaves) with a two-log twig touching the trunk only through leaves
        World world = new World();
        Cell log = new Cell(Material.MANGROVE_LOG, Axis.Y, false, 0, true);
        Cell leaf = new Cell(Material.MANGROVE_LEAVES, null, true, 7, true);
        for (int y = 64; y < 72; y++) world.set(0, y, 0, log);
        for (int dx = -5; dx <= 5; dx++) for (int dz = -2; dz <= 2; dz++) for (int y = 70; y <= 72; y++)
            if (!(dx == 0 && dz == 0 && y < 72)) world.set(dx, y, dz, leaf);
        world.set(4, 71, 0, log).set(5, 71, 1, log);       // the twig, 3 leaves away from the trunk
        // an unmarked log standing on the ground next to the crown is another tree and stays
        world.set(7, 64, 0, LOG).set(7, 65, 0, LOG);
        var result = TimberScanner.scan(world, 0, 64, 0, TimberOptions.Trigger.FIRST_LOG, LIMITS);
        assertEquals(Verdict.TREE, result.verdict());
        assertTrue(result.logs().contains(p(4, 71, 0)));
        assertTrue(result.logs().contains(p(5, 71, 1)));
        assertFalse(result.logs().contains(p(7, 65, 0)));
        // the leaves around the twig are this tree's (the twig no longer counts as a neighbour's wood)
        assertTrue(result.crown().contains(p(5, 71, 0)));
        assertTrue(result.crown().contains(p(5, 72, 1)));
    }

    @Test void aVineStrandHangingPastTheCutGoesWhole() {
        // found on the server: strands from the crown edge hung down past the lowest log and their lower part stayed
        World world = mangrove(new World(), 0, 0, 3, 2);
        for (int y = 69; y >= 64; y--) world.set(3, y, 0, Cell.of(Material.VINE));
        world.set(2, 69, 0, new Cell(Material.MANGROVE_LEAVES, null, false, 6, false));
        var result = TimberScanner.scan(world, 0, 67, 0, TimberOptions.Trigger.FIRST_LOG, LIMITS);
        for (int y = 69; y >= 64; y--) assertTrue(result.attachments().contains(p(3, y, 0)), "vine at " + y);
    }

    @Test void vinesOnTheRootsGoWithThem() {
        World world = mangrove(new World(), 0, 0, 5, 3);
        world.set(3, 64, 1, Cell.of(Material.VINE)); // on the side of the outer arch root (3, 64, 0)
        var result = TimberScanner.scan(world, 0, 67, 0, TimberOptions.Trigger.FIRST_LOG, LIMITS);
        assertTrue(result.attachments().contains(p(3, 64, 1)));
    }

    @Test void waterloggedBlocksLeaveWater() {
        Waterlogged wet = mock(Waterlogged.class);
        when(wet.isWaterlogged()).thenReturn(true);
        assertEquals(Material.WATER, TimberFeature.leftBehind(wet));
        Waterlogged dry = mock(Waterlogged.class);
        assertEquals(Material.AIR, TimberFeature.leftBehind(dry));
        assertEquals(Material.AIR, TimberFeature.leftBehind(mock(BlockData.class)));
    }

    @Test void thePropaguleSinksToTheSwampFloor() {
        // lowest log at 67, roots gone: 66..64 air or water, mud at 63 supports a propagule at 64
        assertEquals(64, TimberReplant.plantY(67, TimberScanner.ROOT_DEPTH, -64, y -> y >= 64, y -> y == 64));
        // a sapling that does not sink keeps its spot or nothing
        assertEquals(Integer.MIN_VALUE, TimberReplant.plantY(67, 0, -64, y -> true, y -> y == 64));
        assertEquals(67, TimberReplant.plantY(67, 0, -64, y -> true, y -> y == 67));
        // something solid on the way: no replant
        assertEquals(Integer.MIN_VALUE, TimberReplant.plantY(67, 16, -64, y -> y != 65, y -> y == 64));
        assertTrue(TimberReplant.sinks(Material.MANGROVE_PROPAGULE));
        assertFalse(TimberReplant.sinks(Material.OAK_SAPLING));
    }
}
