package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

class TreesRepairTest {
    /** One chunk at (0, 0): stone up to y 63, grass at 64, air above unless set. */
    static final class Chunk implements TreesRepair.Column {
        final Map<Long, Material> blocks = new HashMap<>();
        final Set<Long> sideways = new HashSet<>();

        Chunk set(int x, int y, int z, Material m) { blocks.put(TimberScanner.pack(x, y, z), m); return this; }

        @Override public Material type(int x, int y, int z) {
            Material m = blocks.get(TimberScanner.pack(x, y, z));
            if (m != null) return m;
            return y < 64 ? Material.STONE : y == 64 ? Material.GRASS_BLOCK : Material.AIR;
        }

        @Override public boolean upright(int x, int y, int z) {
            return TimberBlocks.family(type(x, y, z)) != null && !sideways.contains(TimberScanner.pack(x, y, z));
        }

        @Override public int highestY(int x, int z) {
            for (int y = 319; y > 64; y--) if (type(x, y, z) != Material.AIR) return y;
            return 64;
        }
    }

    static TreesRepair.Found scan(Chunk chunk) {
        return TreesRepair.scan(chunk, 0, 0, -64, 320, (x, z) -> 1);
    }

    @Test void findsFloatingSnowRingsAndStacks() {
        Chunk chunk = new Chunk();
        // Ring of snow in the air around a trunk at (8, 65..75, 8): the crown under it is gone.
        for (int y = 65; y <= 75; y++) chunk.set(8, y, 8, Material.SPRUCE_LOG);
        chunk.set(7, 70, 8, Material.SNOW).set(9, 70, 8, Material.SNOW).set(8, 70, 7, Material.SNOW).set(8, 70, 9, Material.SNOW);
        // A stack of two layers in the air counts twice, listed once.
        chunk.set(2, 80, 2, Material.SNOW).set(2, 81, 2, Material.SNOW);
        // Snow on the ground, on leaves, on a log top: supported, not found.
        chunk.set(4, 65, 4, Material.SNOW);
        chunk.set(5, 70, 5, Material.SPRUCE_LEAVES).set(5, 71, 5, Material.SNOW);
        chunk.set(8, 76, 8, Material.SNOW);
        var found = scan(chunk);
        assertEquals(5, found.floating().size());
        assertEquals(6, found.stackedFloating());
        assertTrue(found.floating().contains(new TreesRepair.SnowStack(TimberScanner.pack(2, 80, 2), 2)));
        assertFalse(found.floating().stream().anyMatch(stack -> stack.bottom() == TimberScanner.pack(2, 81, 2)));
        assertTrue(found.gaps().isEmpty());
    }

    @Test void findsSnowInsideATrunkOnlyBetweenEqualUprightLogs() {
        Chunk chunk = new Chunk();
        for (int y = 65; y <= 75; y++) chunk.set(8, y, 8, Material.SPRUCE_LOG);
        chunk.set(8, 70, 8, Material.SNOW);
        // Between two different woods, or a sideways log: a build or a branch, left alone.
        for (int y = 65; y <= 70; y++) chunk.set(3, y, 3, Material.OAK_LOG);
        chunk.set(3, 71, 3, Material.SNOW).set(3, 72, 3, Material.BIRCH_LOG);
        chunk.set(12, 65, 12, Material.OAK_LOG).set(12, 66, 12, Material.SNOW).set(12, 67, 12, Material.OAK_LOG);
        chunk.sideways.add(TimberScanner.pack(12, 67, 12));
        var found = scan(chunk);
        assertEquals(java.util.List.of(TimberScanner.pack(8, 70, 8)), found.gaps());
        assertTrue(found.floating().isEmpty());
    }

    @Test void onlyColumnsInsideTheAreaAreSearched() {
        Chunk chunk = new Chunk();
        chunk.set(2, 80, 2, Material.SNOW).set(12, 80, 12, Material.SNOW);
        var found = TreesRepair.scan(chunk, 0, 0, -64, 320, (x, z) -> x < 8 ? 1 : 0);
        assertEquals(java.util.List.of(new TreesRepair.SnowStack(TimberScanner.pack(2, 80, 2), 1)), found.floating());
    }

    @Test void areaContainsBySquareRadius() {
        var area = new TreesRepair.Area(null, 100, -50, 64);
        assertTrue(area.contains(164, 14));
        assertFalse(area.contains(165, -50));
        assertTrue(new TreesRepair.Area(null, 0, 0, -1).contains(1_000_000, -7));
    }
}
