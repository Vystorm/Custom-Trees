package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructureAccess;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import at.esoren.customtrees.GeneratedTreeScanner.TreeBase;
import at.esoren.customtrees.GeneratedTreeScanner.TreeRemoval;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GeneratedTreeScannerTest {
    /** Map-backed world; {@code contains} is limited to the chunks in {@code allowed}. */
    private static final class FakeWorld implements StructureAccess, GeneratedTreeScanner.ChunkReader {
        final Map<StructurePos, Material> blocks = new HashMap<>();
        final java.util.Set<Long> allowed = new java.util.HashSet<>();

        void allow(int chunkX, int chunkZ) {
            allowed.add((long) chunkX << 32 | (chunkZ & 0xFFFFFFFFL));
        }

        void put(int x, int y, int z, Material material) {
            blocks.put(new StructurePos(x, y, z), material);
        }

        Material at(int x, int y, int z) {
            return blocks.getOrDefault(new StructurePos(x, y, z), Material.AIR);
        }

        @Override public Material getType(int x, int y, int z) {
            return contains(x, y, z) ? at(x, y, z) : Material.BARRIER;
        }

        @Override public void setType(int x, int y, int z, Material material) {
            if (contains(x, y, z)) put(x, y, z, material);
        }

        @Override public void setBlockData(int x, int y, int z, BlockData data) {
            throw new UnsupportedOperationException();
        }

        @Override public boolean contains(int x, int y, int z) {
            return y >= 0 && y < 320 && allowed.contains((long) (x >> 4) << 32 | ((z >> 4) & 0xFFFFFFFFL));
        }

        @Override public Material type(int x, int y, int z) {
            return at(x, y, z);
        }

        @Override public int highestY(int x, int z) {
            for (int y = 319; y > 0; y--) if (at(x, y, z) != Material.AIR) return y;
            return 0;
        }
    }

    private static FakeWorld treeAt(int baseX, int baseZ) {
        FakeWorld world = new FakeWorld();
        for (int x = -32; x < 48; x++) for (int z = -32; z < 48; z++) world.put(x, 63, z, Material.GRASS_BLOCK);
        for (int y = 64; y < 72; y++) world.put(baseX, y, baseZ, Material.OAK_LOG);
        for (int x = baseX - 3; x <= baseX + 3; x++)
            for (int z = baseZ - 3; z <= baseZ + 3; z++)
                for (int y = 70; y < 74; y++) if (world.at(x, y, z) == Material.AIR) world.put(x, y, z, Material.OAK_LEAVES);
        return world;
    }

    @Test
    void findsTheTrunkBaseOnSoilOnlyInsideTheChunk() {
        FakeWorld world = treeAt(8, 8);
        // Player-style log wall outside the chunk must never be reported.
        for (int y = 64; y < 67; y++) world.put(20, y, 8, Material.OAK_LOG);
        List<TreeBase> bases = GeneratedTreeScanner.findBases(world, 42L, 0, 0, -64, 320, 80, 1.0);
        assertEquals(List.of(new TreeBase(new StructurePos(8, 64, 8), TreeSpecies.OAK)), bases);
    }

    @Test
    void replacementRollIsDeterministicAndRespectsTheChance() {
        double roll = GeneratedTreeScanner.replacementRoll(1234L, 5, 64, -7);
        assertEquals(roll, GeneratedTreeScanner.replacementRoll(1234L, 5, 64, -7));
        assertTrue(roll >= 0.0 && roll < 1.0);
        assertNotEquals(roll, GeneratedTreeScanner.replacementRoll(1235L, 5, 64, -7));
        FakeWorld world = treeAt(8, 8);
        assertTrue(GeneratedTreeScanner.findBases(world, 42L, 0, 0, -64, 320, 80, 0.0).isEmpty());
    }

    @Test
    void removalNeverTouchesBlocksOutsideTheAllowedChunks() {
        // Tree at the chunk edge; its crown and a neighbouring log wall reach into chunk (1, 0).
        FakeWorld world = treeAt(15, 8);
        for (int y = 64; y < 70; y++) world.put(18, y, 8, Material.SPRUCE_LOG);
        world.put(17, 66, 9, Material.OAK_LEAVES);
        world.allow(0, 0);
        TreeBase base = new TreeBase(new StructurePos(15, 64, 8), TreeSpecies.OAK);
        TreeRemoval removal = GeneratedTreeScanner.measure(world, base, (x, y, z) -> false);
        int removed = GeneratedTreeScanner.remove(world, removal, (x, y, z) -> false);

        assertTrue(removed > 0);
        assertEquals(Material.AIR, world.at(15, 64, 8));
        assertEquals(Material.AIR, world.at(13, 71, 8));
        for (int y = 64; y < 70; y++) assertEquals(Material.SPRUCE_LOG, world.at(18, y, 8));
        assertEquals(Material.OAK_LEAVES, world.at(17, 66, 9));
        assertEquals(Material.OAK_LEAVES, world.at(16, 71, 8));
        assertEquals(Material.GRASS_BLOCK, world.at(15, 63, 8));
    }

    @Test
    void removalKeepsBlocksBuiltByEarlierPasses() {
        FakeWorld world = treeAt(8, 8);
        world.allow(0, 0);
        world.put(2, 66, 2, Material.OAK_LOG);
        TreeBase base = new TreeBase(new StructurePos(8, 64, 8), TreeSpecies.OAK);
        GeneratedTreeScanner.PositionFilter keep = (x, y, z) -> x == 2 && z == 2;
        GeneratedTreeScanner.remove(world, GeneratedTreeScanner.measure(world, base, keep), keep);
        assertEquals(Material.OAK_LOG, world.at(2, 66, 2));
        assertEquals(Material.AIR, world.at(8, 66, 8));
    }

    @Test
    void jungleBushesAndFallenTreeStumpsAreNotReplaced() {
        FakeWorld world = treeAt(8, 8);
        // Vanilla jungle bush: one jungle log on grass under oak leaves.
        world.put(3, 64, 3, Material.JUNGLE_LOG);
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) world.put(3 + dx, 65, 3 + dz, Material.OAK_LEAVES);
        // Stump of a fallen tree (the lying log is a few blocks away).
        world.put(12, 64, 3, Material.SPRUCE_LOG);
        List<TreeBase> bases = GeneratedTreeScanner.findBases(world, 42L, 0, 0, -64, 320, 80, 1.0);
        assertEquals(List.of(new TreeBase(new StructurePos(8, 64, 8), TreeSpecies.OAK)), bases);
        // A small but real tree (three logs) still counts.
        world.put(3, 65, 3, Material.JUNGLE_LOG);
        world.put(3, 66, 3, Material.JUNGLE_LOG);
        assertEquals(2, GeneratedTreeScanner.findBases(world, 42L, 0, 0, -64, 320, 80, 1.0).size());
    }

    @Test
    void snowOnTheReplacedTreeGoesWithIt() {
        // Cold biome: the generator laid snow on the crown and on the ground. Left behind, the crown snow floated in
        // rings where the old leaves were and blocked the new trunk.
        FakeWorld world = treeAt(8, 8);
        world.allow(0, 0);
        for (int x = 5; x <= 11; x++) for (int z = 5; z <= 11; z++) world.put(x, 74, z, Material.SNOW);
        world.put(2, 64, 2, Material.SNOW);
        world.put(8, 72, 8, Material.OAK_LOG);
        world.put(8, 73, 8, Material.OAK_LOG);
        TreeBase base = new TreeBase(new StructurePos(8, 64, 8), TreeSpecies.OAK);
        var removed = GeneratedTreeScanner.removeCounting(world, GeneratedTreeScanner.measure(world, base, (x, y, z) -> false), (x, y, z) -> false);
        assertEquals(49, removed.snow());
        for (int x = 5; x <= 11; x++) for (int z = 5; z <= 11; z++) assertEquals(Material.AIR, world.at(x, 74, z));
        assertEquals(Material.SNOW, world.at(2, 64, 2), "snow on the ground stays");
        // Snow on a block the pass keeps stays too.
        FakeWorld kept = treeAt(8, 8);
        kept.allow(0, 0);
        kept.put(6, 74, 6, Material.SNOW);
        kept.put(6, 72, 6, Material.OAK_LOG); // the kept leaf belongs to a tree an earlier pass built
        GeneratedTreeScanner.PositionFilter keep = (x, y, z) -> x == 6 && z == 6 && (y == 73 || y == 72);
        GeneratedTreeScanner.removeCounting(kept, GeneratedTreeScanner.measure(kept, base, keep), keep);
        assertEquals(Material.OAK_LEAVES, kept.at(6, 73, 6));
        assertEquals(Material.SNOW, kept.at(6, 74, 6));
    }

    @Test
    void azaleaTreesOnRootedDirtAreAWildKindAndTheirRootedDirtStays() {
        FakeWorld world = treeAt(8, 8);
        world.put(8, 63, 8, Material.ROOTED_DIRT);
        world.put(8, 62, 8, Material.ROOTED_DIRT);
        world.put(8, 50, 8, Material.HANGING_ROOTS);
        for (int x = 5; x <= 11; x++) for (int z = 5; z <= 11; z++) for (int y = 70; y < 74; y++)
            if (world.at(x, y, z) == Material.OAK_LEAVES) world.put(x, y, z, (x + z) % 3 == 0 ? Material.FLOWERING_AZALEA_LEAVES : Material.AZALEA_LEAVES);
        List<TreeBase> bases = GeneratedTreeScanner.findBases(world, 42L, 0, 0, -64, 320, 80, 1.0);
        assertEquals(List.of(new TreeBase(new StructurePos(8, 64, 8), TreeSpecies.OAK, "azalea")), bases);
        assertEquals(GeneratedTreeScanner.WildKind.AZALEA, bases.getFirst().wild());
        world.allow(0, 0);
        GeneratedTreeScanner.removeCounting(world, GeneratedTreeScanner.measure(world, bases.getFirst(), (x, y, z) -> false), (x, y, z) -> false);
        // logs and every crown leaf within the decay reach of the trunk are gone
        for (int y = 64; y < 74; y++) for (int x = 5; x <= 11; x++) for (int z = 5; z <= 11; z++)
            if (Math.abs(x - 8) + Math.abs(z - 8) + Math.max(0, y - 71) <= 6)
                assertEquals(Material.AIR, world.at(x, y, z), "azalea tree block left at " + x + " " + y + " " + z);
        assertEquals(Material.ROOTED_DIRT, world.at(8, 63, 8));
        assertEquals(Material.ROOTED_DIRT, world.at(8, 62, 8));
        assertEquals(Material.HANGING_ROOTS, world.at(8, 50, 8));
    }

    /** A vanilla-like huge red mushroom: stem 5 high, top 3x3, walls 5x5 without corners for three layers. */
    private static void redMushroom(FakeWorld world, int x, int z) {
        for (int y = 64; y < 69; y++) world.put(x, y, z, Material.MUSHROOM_STEM);
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) world.put(x + dx, 69, z + dz, Material.RED_MUSHROOM_BLOCK);
        for (int y = 66; y < 69; y++) for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++)
            if ((Math.abs(dx) == 2) != (Math.abs(dz) == 2)) world.put(x + dx, y, z + dz, Material.RED_MUSHROOM_BLOCK);
    }

    @Test
    void hugeMushroomsAreFoundByTheirCapAndRemovedWithItButNotTheNeighbour() {
        FakeWorld world = new FakeWorld();
        for (int x = -32; x < 48; x++) for (int z = -32; z < 48; z++) world.put(x, 63, z, Material.MYCELIUM);
        redMushroom(world, 6, 8);
        // a brown one next to it: flat cap 7x7 without corners
        for (int y = 64; y < 70; y++) world.put(11, y, 8, Material.MUSHROOM_STEM);
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++)
            if (!(Math.abs(dx) == 3 && Math.abs(dz) == 3) && world.at(11 + dx, 70, 8 + dz) == Material.AIR) world.put(11 + dx, 70, 8 + dz, Material.BROWN_MUSHROOM_BLOCK);
        List<TreeBase> bases = GeneratedTreeScanner.findBases(world, 42L, 0, 0, -64, 320, 80, 1.0);
        assertEquals(2, bases.size(), bases.toString());
        assertTrue(bases.contains(new TreeBase(new StructurePos(6, 64, 8), null, "red_mushroom")), bases.toString());
        assertTrue(bases.contains(new TreeBase(new StructurePos(11, 64, 8), null, "brown_mushroom")), bases.toString());
        // overworld mushrooms are no Nether kinds and vice versa
        assertTrue(GeneratedTreeScanner.findBases(world, 42L, 0, 0, -64, 320, 80, 1.0, true).isEmpty());
        for (int cx = -1; cx <= 1; cx++) for (int cz = -1; cz <= 1; cz++) world.allow(cx, cz);
        TreeBase red = new TreeBase(new StructurePos(6, 64, 8), null, "red_mushroom");
        GeneratedTreeScanner.removeCounting(world, GeneratedTreeScanner.measure(world, red, (x, y, z) -> false), (x, y, z) -> false);
        for (int y = 64; y < 70; y++) for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++)
            assertNotEquals(Material.RED_MUSHROOM_BLOCK, world.at(6 + dx, y, 8 + dz), "cap left at " + dx + " " + y + " " + dz);
        assertEquals(Material.AIR, world.at(6, 66, 8));
        for (int y = 64; y < 70; y++) assertEquals(Material.MUSHROOM_STEM, world.at(11, y, 8));
        assertEquals(Material.BROWN_MUSHROOM_BLOCK, world.at(9, 70, 8), "the neighbour keeps its cap");
        assertEquals(Material.MYCELIUM, world.at(6, 63, 8));
    }

    @Test
    void netherFungiAreFoundOnEveryFloorAndTakeTheirVinesAlong() {
        FakeWorld world = new FakeWorld();
        for (int x = -16; x < 32; x++) for (int z = -16; z < 32; z++) {
            world.put(x, 127, z, Material.BEDROCK);
            world.put(x, 31, z, Material.CRIMSON_NYLIUM);
            world.put(x, 70, z, Material.WARPED_NYLIUM);
        }
        // a crimson fungus on the low floor, a warped one on a ledge above it
        for (int y = 32; y < 38; y++) world.put(8, y, 8, Material.CRIMSON_STEM);
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int y = 36; y < 39; y++)
            if (world.at(8 + dx, y, 8 + dz) == Material.AIR) world.put(8 + dx, y, 8 + dz, (dx + dz) % 4 == 0 ? Material.SHROOMLIGHT : Material.NETHER_WART_BLOCK);
        world.put(10, 35, 8, Material.WEEPING_VINES_PLANT);
        world.put(10, 34, 8, Material.WEEPING_VINES);
        for (int y = 71; y < 76; y++) world.put(4, y, 4, Material.WARPED_STEM);
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) if (world.at(4 + dx, 76, 4 + dz) == Material.AIR) world.put(4 + dx, 76, 4 + dz, Material.WARPED_WART_BLOCK);
        world.put(4, 77, 4, Material.TWISTING_VINES_PLANT);
        world.put(4, 78, 4, Material.TWISTING_VINES);
        List<TreeBase> bases = GeneratedTreeScanner.findBases(world, 42L, 0, 0, 0, 256, 80, 1.0, true);
        assertTrue(bases.contains(new TreeBase(new StructurePos(8, 32, 8), null, "crimson_fungus")), bases.toString());
        assertTrue(bases.contains(new TreeBase(new StructurePos(4, 71, 4), null, "warped_fungus")), bases.toString());
        assertEquals(2, bases.size(), bases.toString());
        // the overworld pass does not take Nether fungi
        assertTrue(GeneratedTreeScanner.findBases(world, 42L, 0, 0, 0, 256, 80, 1.0, false).stream().noneMatch(b -> b.wild() != null && b.wild().nether()));
        for (int cx = -1; cx <= 1; cx++) for (int cz = -1; cz <= 1; cz++) world.allow(cx, cz);
        GeneratedTreeScanner.removeCounting(world, GeneratedTreeScanner.measure(world, bases.stream().filter(b -> b.kind().equals("crimson_fungus")).findFirst().orElseThrow(), (x, y, z) -> false), (x, y, z) -> false);
        GeneratedTreeScanner.removeCounting(world, GeneratedTreeScanner.measure(world, bases.stream().filter(b -> b.kind().equals("warped_fungus")).findFirst().orElseThrow(), (x, y, z) -> false), (x, y, z) -> false);
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) for (int y = 32; y < 127; y++) {
            Material m = world.at(x, y, z);
            assertTrue(m == Material.AIR || m == Material.WARPED_NYLIUM, "left " + m + " at " + x + " " + y + " " + z);
        }
    }

    @Test
    void replacementTakesOnlyItsOwnTreeNotTheNeighbours() {
        // Two oaks 5 blocks apart whose crowns touch: removing the first one must leave the second whole.
        FakeWorld world = treeAt(8, 8);
        for (int y = 64; y < 72; y++) world.put(13, y, 8, Material.OAK_LOG);
        for (int x = 10; x <= 16; x++) for (int z = 5; z <= 11; z++) for (int y = 70; y < 74; y++)
            if (world.at(x, y, z) == Material.AIR) world.put(x, y, z, Material.OAK_LEAVES);
        world.put(13, 67, 7, Material.VINE);
        world.put(7, 67, 8, Material.VINE);
        world.put(7, 66, 8, Material.VINE);
        world.allow(0, 0);
        TreeBase base = new TreeBase(new StructurePos(8, 64, 8), TreeSpecies.OAK);
        TreeRemoval removal = GeneratedTreeScanner.measure(world, base, (x, y, z) -> false);
        assertEquals(8, removal.logs().size());
        GeneratedTreeScanner.remove(world, removal, (x, y, z) -> false);
        for (int y = 64; y < 72; y++) assertEquals(Material.OAK_LOG, world.at(13, y, 8), "neighbour trunk stays");
        assertEquals(Material.OAK_LEAVES, world.at(14, 72, 8), "neighbour crown stays");
        assertEquals(Material.OAK_LEAVES, world.at(11, 72, 8), "leaves closer to the neighbour stay");
        assertEquals(Material.AIR, world.at(9, 72, 8), "own leaves go");
        assertEquals(Material.AIR, world.at(5, 70, 5), "own crown edge goes");
        assertEquals(Material.AIR, world.at(7, 66, 8), "a vine hanging on the trunk goes with the one above it");
        assertEquals(Material.VINE, world.at(13, 67, 7), "the neighbour's vine stays");
        for (int y = 64; y < 72; y++) assertEquals(Material.AIR, world.at(8, y, 8));
    }

    @Test
    void measurementIsBoundedByTheMaximumRadius() {
        FakeWorld world = treeAt(8, 8);
        world.allow(0, 0);
        world.allow(1, 0);
        world.allow(2, 0);
        for (int x = 8; x < 40; x++) world.put(x, 68, 8, Material.OAK_LOG);
        TreeRemoval removal = GeneratedTreeScanner.measure(world,
                new TreeBase(new StructurePos(8, 64, 8), TreeSpecies.OAK), (x, y, z) -> false);
        assertEquals(GeneratedTreeScanner.MAX_REMOVAL_RADIUS, removal.radius());
    }

    /** Mangrove on mud: roots 64..66 under the trunk and arches out, trunk 67..72, leaves around the top. */
    private static void mangrove(FakeWorld world, int x, int z) {
        for (int y = 64; y <= 66; y++) world.put(x, y, z, Material.MANGROVE_ROOTS);
        for (int k = 1; k <= 3; k++) {
            int y = Math.max(64, 66 - k);
            world.put(x + k, y, z, Material.MANGROVE_ROOTS); world.put(x - k, y, z, Material.MANGROVE_ROOTS);
            world.put(x, y, z + k, Material.MANGROVE_ROOTS); world.put(x, y, z - k, Material.MANGROVE_ROOTS);
        }
        world.put(x + 2, 65, z, Material.MOSS_CARPET);
        for (int y = 67; y < 73; y++) world.put(x, y, z, Material.MANGROVE_LOG);
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int y = 71; y < 74; y++)
            if (world.at(x + dx, y, z + dz) == Material.AIR) world.put(x + dx, y, z + dz, Material.MANGROVE_LEAVES);
    }

    @Test
    void aReplacedMangroveTakesItsOwnRootsAndLeavesTheNeighboursRoots() {
        FakeWorld world = new FakeWorld();
        for (int cx = -2; cx <= 2; cx++) for (int cz = -2; cz <= 2; cz++) world.allow(cx, cz);
        for (int x = -32; x < 48; x++) for (int z = -32; z < 48; z++) world.put(x, 63, z, Material.MUD);
        mangrove(world, 0, 0);
        mangrove(world, 6, 0);
        TreeRemoval removal = GeneratedTreeScanner.measure(world, new TreeBase(new StructurePos(0, 67, 0), TreeSpecies.MANGROVE), (x, y, z) -> false);
        java.util.Set<StructurePos> wet = java.util.Set.of(new StructurePos(-3, 64, 0));
        GeneratedTreeScanner.removeCounting(world, removal, (x, y, z) -> false, (x, y, z) -> wet.contains(new StructurePos(x, y, z)));
        for (int y = 64; y <= 66; y++) assertEquals(Material.AIR, world.at(0, y, 0), "own root column at " + y);
        assertEquals(Material.AIR, world.at(2, 64, 0));
        assertEquals(Material.WATER, world.at(-3, 64, 0), "a waterlogged root leaves water");
        assertEquals(Material.AIR, world.at(2, 65, 0), "moss carpet on a removed root");
        // the neighbour keeps its roots, its carpet and the tie in the middle
        for (int y = 64; y <= 66; y++) assertEquals(Material.MANGROVE_ROOTS, world.at(6, y, 0));
        assertEquals(Material.MANGROVE_ROOTS, world.at(4, 64, 0));
        assertEquals(Material.MANGROVE_ROOTS, world.at(3, 64, 0));
        assertEquals(Material.MOSS_CARPET, world.at(8, 65, 0));
        assertEquals(Material.MANGROVE_LOG, world.at(6, 70, 0));
        assertEquals(Material.MUD, world.at(0, 63, 0));
    }
}
