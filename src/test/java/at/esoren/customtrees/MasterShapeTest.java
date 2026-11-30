package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

/** Every shipped master tree, planned as on a server: the owner's rules hold at every world height. */
class MasterShapeTest {
    private static final MasterPlan.Limits LIMITS = new MasterPlan.Limits(750_000, 160, 80);

    /** Room above the ground: 384-high world from y 64 (255), 256-high world from y 64 (192), ground at y 0 of a
     *  -64..320 world (320), high ground at y 220 (100). */
    private static final int[] ROOMS = {255, 192, 320, 100};

    private static MasterRunes.Burn burn(MasterRecipe r) {
        return new MasterRunes.Burn(List.of(r.rune()), false, MasterRunes.RingStyle.ROUGH, false, Math.PI / 2);
    }

    @Test void givenEveryShippedMaster_whenPlannedAtSeveralWorldHeights_thenEveryRuleHolds() {
        MasterRecipes all = MasterRecipes.builtIn();
        assertTrue(all.all().size() >= 14, "all masters this API knows (poplar needs 26.3): " + all.all().keySet());
        StringBuilder report = new StringBuilder();
        for (MasterRecipe r : all.all().values()) for (int room : ROOMS) {
            var o = MasterPlan.plan(r, 7, room, 14, burn(r), LIMITS);
            assertNotNull(o.plan(), r.key() + " at room " + room + " refused: " + (o.refusal() == null ? "" : o.refusal().key() + Arrays.toString(o.refusal().args())));
            MasterPlan p = o.plan();
            String at = r.key() + " room " + room;
            assertTrue(p.crownRadius >= 1.33 * p.rootReach, at + ": crown " + p.crownRadius + " vs roots " + p.rootReach);
            assertTrue(p.size() <= LIMITS.maxBlocks(), at + ": " + p.size() + " blocks");
            assertTrue(p.crownRadius <= LIMITS.maxCrownRadius(), at + ": crown " + p.crownRadius);
            assertEquals(0, p.clippedTop, at + ": blocks cut at the build height");
            int top = Arrays.stream(p.blocks).mapToInt(MasterPlan::y).max().orElse(0);
            assertTrue(top < room, at + ": top block y " + top + " must stay below the build height (room " + room + ")");
            // heights are shares of the room up to the build height; the broad masters (acacia 0.64 H, dark oak, cherry) end lower by design
            assertTrue(top >= room * .55, at + ": the tree is sized by the room up to the build height, top " + top);
            assertTrue(p.decoration > 20, at + ": rune burnt in (" + p.decoration + " blocks)");
            assertWoodConnected(p, at);
            for (Material m : MasterPalette.materials(r)) if (m != null && m.name().endsWith("_LEAVES")) assertTrue(MasterPalette.persistentLeaves(m));
            if (room == 255) report.append(String.format(java.util.Locale.ROOT, "%s %,d blocks crown %.0f roots %.0f%n", r.key(), p.size(), p.crownRadius, p.rootReach));
        }
        System.out.print(report);
    }

    @Test void givenTheThreeLargestMasters_whenPlanned_thenTheyStayUnderTheOldCapOrTheMasterCap() {
        MasterRecipes all = MasterRecipes.builtIn();
        // the dark oak's thinned canopy: markedly below round 4's 749,000 blocks
        assertTrue(MasterPlan.plan(all.get("dark_oak"), 7, 255, 14, burn(all.get("dark_oak")), LIMITS).plan().size() < 620_000);
        for (String key : List.of("oak", "cherry", "dark_oak"))
            assertTrue(MasterPlan.plan(all.get(key), 7, 255, 14, burn(all.get(key)), LIMITS).plan().size() <= 750_000, key);
    }

    @Test void givenOneSeed_whenPlannedTwice_thenTheBlocksAreIdentical_andAnotherSeedGrowsAnotherTree() {
        MasterRecipe oak = MasterRecipes.builtIn().get("oak");
        long[] a = MasterPlan.plan(oak, 42, 255, 14, burn(oak), LIMITS).plan().blocks;
        long[] b = MasterPlan.plan(oak, 42, 255, 14, burn(oak), LIMITS).plan().blocks;
        assertArrayEquals(a, b);
        long[] c = MasterPlan.plan(oak, 43, 255, 14, burn(oak), LIMITS).plan().blocks;
        assertFalse(Arrays.equals(a, c));
        // and they differ clearly, not in a handful of blocks
        java.util.Set<Long> sa = new java.util.HashSet<>(); for (long v : a) sa.add(v & ~0x3FFFL);
        int same = 0; for (long v : c) if (sa.contains(v & ~0x3FFFL)) same++;
        assertTrue(same < c.length * .8, "two seeds share " + same + " of " + c.length + " positions");
    }

    @Test void givenTooLittleRoom_whenPlanned_thenRefusedWithAReason() {
        MasterRecipe oak = MasterRecipes.builtIn().get("oak");
        var o = MasterPlan.plan(oak, 7, 60, 14, burn(oak), LIMITS);
        assertNull(o.plan());
        assertEquals("master.refused-low", o.refusal().key());
        var tight = MasterPlan.plan(oak, 7, 255, 14, burn(oak), new MasterPlan.Limits(100_000, 160, 80));
        assertEquals("master.refused-blocks", tight.refusal().key());
        var narrow = MasterPlan.plan(MasterRecipes.builtIn().get("acacia"), 7, 255, 14, burn(oak), new MasterPlan.Limits(750_000, 60, 80));
        assertNotNull(narrow.plan(), "a crown above the cap is scaled into it");
        assertTrue(narrow.plan().crownRadius <= 60);
    }

    @Test void givenAPlan_whenOrderedForPlacement_thenEveryBlockComesOnceChunkByChunkBottomUp() {
        MasterRecipe spruce = MasterRecipes.builtIn().get("spruce");
        MasterPlan p = MasterPlan.plan(spruce, 7, 255, 14, burn(spruce), LIMITS).plan();
        MasterPlan.Order o = p.ordered(1000, -300);
        assertEquals(p.size(), o.blocks().length);
        long[] sorted = o.blocks().clone(), orig = p.blocks.clone();
        Arrays.sort(sorted); Arrays.sort(orig);
        assertArrayEquals(orig, sorted);
        for (int c = 0; c < o.chunks().length; c++) {
            int lastY = Integer.MIN_VALUE;
            for (int i = o.starts()[c]; i < o.starts()[c + 1]; i++) {
                long b = o.blocks()[i];
                assertEquals(o.chunks()[c], MasterPlan.chunkKey(1000 + MasterPlan.x(b), -300 + MasterPlan.z(b)));
                assertTrue(MasterPlan.y(b) >= lastY);
                lastY = MasterPlan.y(b);
                assertEquals(c, o.chunkOf(i));
            }
        }
        // the trunk's chunk comes first
        assertEquals(MasterPlan.chunkKey(1000, -300), o.chunks()[0]);
    }

    /** All wood and burnt blocks touch each other (edges and corners count); only the fallen limb lies apart. */
    static void assertWoodConnected(MasterPlan p, String at) {
        Map<Long, Boolean> wood = new HashMap<>();
        long start = Long.MIN_VALUE;
        for (long b : p.blocks) {
            byte k = (byte) MasterPlan.kind(b);
            if (!(MasterGrid.wood(k) || MasterGrid.decoration(k))) continue;
            long key = key(MasterPlan.x(b), MasterPlan.y(b), MasterPlan.z(b));
            wood.put(key, false);
            if (start == Long.MIN_VALUE || Math.abs(MasterPlan.x(b)) + Math.abs(MasterPlan.z(b)) < 3 && MasterPlan.y(b) == 0) start = key;
        }
        ArrayDeque<Long> queue = new ArrayDeque<>(List.of(start));
        wood.put(start, true);
        int seen = 1;
        while (!queue.isEmpty()) {
            long k = queue.poll();
            int x = (int) (k >> 40) - 2048, y = (int) ((k >> 20) & 0xFFFFF) - 2048, z = (int) (k & 0xFFFFF) - 2048;
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                long n = key(x + dx, y + dy, z + dz);
                Boolean v = wood.get(n);
                if (v == null || v) continue;
                wood.put(n, true); seen++; queue.add(n);
            }
        }
        assertEquals(wood.size(), seen, at + ": " + (wood.size() - seen) + " wood blocks are not joined to the tree");
    }

    private static long key(int x, int y, int z) { return ((long) (x + 2048) << 40) | ((long) (y + 2048) << 20) | (z + 2048); }
}
