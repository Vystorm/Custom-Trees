package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class GroundCoverTest {
    /** Flat chunk at 0..15: grass at y 63, air above, one biome; single blocks can be set. */
    static final class Flat implements GroundCover.Reader {
        final Map<Long, Material> blocks = new HashMap<>();
        String biome = "minecraft:forest";
        int reads;

        Flat set(int x, int y, int z, Material m) { blocks.put(FreshChunks.pack(x, y, z), m); return this; }

        @Override public Material type(int x, int y, int z) {
            reads++;
            Material m = blocks.get(FreshChunks.pack(x, y, z));
            if (m != null) return m;
            return y <= 63 ? (y == 63 ? Material.GRASS_BLOCK : Material.DIRT) : Material.AIR;
        }

        @Override public int highestY(int x, int z) {
            for (int y = 90; y > 63; y--) if (blocks.containsKey(FreshChunks.pack(x, y, z)) && blocks.get(FreshChunks.pack(x, y, z)) != Material.AIR) return y;
            return 63;
        }

        @Override public String biome(int x, int y, int z) { return biome; }
    }

    static GroundCover defaults() throws Exception {
        return GroundCover.load(ForestMixTest.jarConfig(), biome -> true, true);
    }

    @Test void shippedDefaultsLoadAndSkipJungles() throws Exception {
        GroundCover cover = defaults();
        assertTrue(cover.problems().isEmpty(), cover.problems().toString());
        assertNull(cover.byBiome().get("minecraft:jungle"), "vanilla already fills jungles with bushes");
        assertNull(cover.byBiome().get("minecraft:bamboo_jungle"));
        assertTrue(cover.byBiome().get("minecraft:taiga").stream().noneMatch(s -> s.kind().shape() == GroundCover.Shape.BERRIES),
                "vanilla taiga has common berry bushes");
        assertTrue(cover.byBiome().get("minecraft:forest").stream().anyMatch(s -> s.kind().shape() == GroundCover.Shape.HEDGE));
    }

    @Test void hedgeSwitchDropsHedgesOnly() throws Exception {
        GroundCover cover = GroundCover.load(ForestMixTest.jarConfig(), biome -> true, true, false);
        assertTrue(cover.byBiome().values().stream().flatMap(List::stream).noneMatch(s -> s.kind().shape() == GroundCover.Shape.HEDGE));
        assertFalse(cover.byBiome().get("minecraft:forest").isEmpty());
        assertFalse(GroundCover.load(ForestMixTest.jarConfig(), biome -> true, false).enabled());
    }

    @Test void densityOverManyChunksMatchesTheConfigAndStaysInside() throws Exception {
        GroundCover cover = defaults();
        Flat flat = new Flat();
        int total = 0;
        for (long seed = 0; seed < 2000; seed++) {
            flat.reads = 0;
            List<GroundCover.Placement> spots = cover.choose(flat, seed, 0, 0, -64);
            assertTrue(flat.reads < 25_000, "bounded work per chunk: " + flat.reads);
            total += spots.size();
            for (var p : spots) for (int[] c : p.run()) {
                assertTrue(c[0] >= GroundCover.EDGE && c[0] < 16 - GroundCover.EDGE && c[2] >= GroundCover.EDGE && c[2] < 16 - GroundCover.EDGE);
                BlockPlan plan = GroundCover.shape(p);
                if (plan != null) for (StructurePos pos : plan.cells.keySet())
                    assertTrue(pos.x() >= 0 && pos.x() < 16 && pos.z() >= 0 && pos.z() < 16, "never in a neighbour chunk");
            }
        }
        double perChunk = total / 2000.0;
        // forest lists 0.8 bush + 0.4 clump + 0.6 hedge per chunk; spots too close to another one (4 blocks) are dropped
        assertTrue(perChunk > 1.2 && perChunk <= 1.8, "forest per chunk " + perChunk);
    }

    @Test void noCoverNextToBuiltBlocksOrOnTallPlants() throws Exception {
        GroundCover cover = defaults();
        Flat village = new Flat();
        for (int x = 0; x < 16; x += 3) for (int z = 0; z < 16; z += 3) village.set(x, 63, z, Material.DIRT_PATH);
        for (long seed = 0; seed < 500; seed++) assertTrue(cover.choose(village, seed, 0, 0, -64).isEmpty());
        Flat tall = new Flat();
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) tall.set(x, 64, z, Material.TALL_GRASS);
        for (long seed = 0; seed < 500; seed++) assertTrue(cover.choose(tall, seed, 0, 0, -64).isEmpty());
        Flat other = new Flat();
        other.biome = "minecraft:jungle";
        for (long seed = 0; seed < 200; seed++) assertTrue(cover.choose(other, seed, 0, 0, -64).isEmpty());
    }

    @Test void hedgesAreIrregularRunsThatFollowTheGround() throws Exception {
        GroundCover.Kind kind = GroundCover.Kind.parse("oak-hedge");
        Flat flat = new Flat();
        int straight = 0, runs = 0;
        for (long seed = 0; seed < 400; seed++) {
            List<int[]> run = GroundCover.run(flat, new java.util.Random(seed), 7, 63, 7, 0, 0, -64);
            assertTrue(run.size() >= 1 && run.size() <= GroundCover.MAX_HEDGE);
            if (run.size() < 4) continue;
            runs++;
            boolean sameX = run.stream().allMatch(c -> c[0] == run.get(0)[0]), sameZ = run.stream().allMatch(c -> c[2] == run.get(0)[2]);
            if (sameX || sameZ) straight++;
            BlockPlan plan = GroundCover.hedge(new GroundCover.Placement(kind, 7, 63, 7, false, seed, run));
            assertTrue(plan.finish(p -> true));
            assertTrue(plan.count(BlockPlan.Kind.LOG) >= 1);
            for (var e : plan.cells.entrySet()) {
                if (e.getValue().kind() == BlockPlan.Kind.LOG) assertEquals(63, e.getKey().y(), "hedge logs are hidden in the ground");
                else assertTrue(e.getKey().y() == 64 || e.getKey().y() == 65, "1 to 2 high");
            }
        }
        assertTrue(straight < runs / 2, "most hedges bend: " + straight + " of " + runs);
        // a step of 2 ends the run (it follows the terrain up or down one block only)
        Flat step = new Flat();
        for (int x = 8; x < 16; x++) for (int z = 0; z < 16; z++) { step.set(x, 64, z, Material.DIRT); step.set(x, 65, z, Material.GRASS_BLOCK); }
        for (long seed = 0; seed < 200; seed++) {
            List<int[]> run = GroundCover.run(step, new java.util.Random(seed), 7, 63, 7, 0, 0, -64);
            for (int[] c : run) assertEquals(63, c[1]);
        }
    }

    @Test void bushShapesBehaveLikeVanillaBushes() {
        for (String id : List.of("oak-bush", "spruce-clump", "azalea-bush", "birch-hedge")) {
            GroundCover.Kind kind = GroundCover.Kind.parse(id);
            assertNotNull(kind, id);
            for (long seed = 0; seed < 100; seed++) {
                GroundCover.Placement p = new GroundCover.Placement(kind, 7, 63, 7, false, seed);
                BlockPlan plan = GroundCover.shape(p);
                assertTrue(plan.finish(pos -> true));
                assertTrue(plan.count(BlockPlan.Kind.LOG) < GeneratedTreeScanner.MIN_TREE_LOGS, "a bush is no tree for timber or the tree pass");
                for (var cell : plan.cells.values()) if (cell.leaves()) assertTrue(cell.distance() <= 3);
            }
        }
        assertNull(GroundCover.Kind.parse("palm-bush"));
        assertEquals(GroundCover.Shape.BERRIES, GroundCover.Kind.parse("sweet-berries").shape());
    }

    @Test void onlyTheBuriedLogMayTakeTheGround() {
        GroundCover.Placement clump = new GroundCover.Placement(GroundCover.Kind.parse("oak-clump"), 5, 63, 5, false, 1);
        assertTrue(GroundCover.placeable(clump, new StructurePos(5, 63, 5), Material.GRASS_BLOCK));
        assertFalse(GroundCover.placeable(clump, new StructurePos(6, 63, 5), Material.GRASS_BLOCK));
        assertTrue(GroundCover.placeable(clump, new StructurePos(6, 64, 5), Material.AIR));
        assertFalse(GroundCover.placeable(clump, new StructurePos(6, 64, 5), Material.TALL_GRASS));
        assertFalse(GroundCover.placeable(clump, new StructurePos(6, 64, 5), Material.OAK_PLANKS));
    }

    @Test void badEntriesAreReported() throws Exception {
        YamlConfiguration c = new YamlConfiguration();
        c.loadFromString("ground-cover:\n  density-percent: 900\n  groups:\n    a:\n      biomes: [minecraft:forest]\n      per-chunk: {palm-bush: 1, oak-bush: 20}\n");
        GroundCover cover = GroundCover.load(c, b -> true, true);
        assertEquals(3, cover.problems().size(), cover.problems().toString());
        assertEquals(400, cover.densityPercent(), 1e-9);
        assertEquals(GroundCover.MAX_PER_CHUNK, cover.byBiome().get("minecraft:forest").get(0).perChunk(), 1e-9);
    }
}
