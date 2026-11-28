package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.WorldTreePlan;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

class WorldFormTest {
    /** Defaults of config.yml and Core's height bonus per species (3x3 / 5x5). */
    private static final int GIANT_MIN = 36, GIANT_MAX = 48, GIANT_RADIUS = 11;
    private static final int COLOSSAL_MIN = 52, COLOSSAL_MAX = 68, COLOSSAL_RADIUS = 17;

    private static int bonus(TreeSpecies species, int width) {
        return switch (species) {
            case DARK_OAK -> width == 3 ? 8 : 12;
            case BIRCH, SPRUCE -> width == 3 ? 6 : 8;
            case JUNGLE -> width == 3 ? 12 : 16;
            case MANGROVE, PALE_OAK -> width == 3 ? 6 : 10;
            default -> 0;
        };
    }

    private static Map<StructurePos, Material> plan(TreeSpecies species, int width, long seed) {
        return width == 3
                ? WorldForm.plan(species, 3, seed, GIANT_MIN, GIANT_MAX, GIANT_RADIUS, bonus(species, 3))
                : WorldForm.plan(species, 5, seed, COLOSSAL_MIN, COLOSSAL_MAX, COLOSSAL_RADIUS, bonus(species, 5));
    }

    @Test
    void theTenWideCopyGrowsCoresWorldTreeBlockForBlock() {
        for (TreeSpecies species : TreeSpecies.values()) {
            if (species.sapling == Material.OAK_SAPLING && species != TreeSpecies.OAK) continue; // pale oak on old servers
            Map<StructurePos, Material> core = WorldTreePlan.generate(species.sapling, new StructurePos(0, 0, 0), 4711L, 48, 16);
            Map<StructurePos, Material> copy = ScaledWorldTree.plan(species, 10, 4711L, 48, 16);
            assertEquals(core, copy, species.name());
        }
    }

    @Test
    void theShareDecidesPerPositionAndStaysTheSame() {
        int chosen = 0, differentNeighbours = 0;
        for (int x = 0; x < 100; x++) for (int z = 0; z < 100; z++) {
            assertFalse(WorldForm.chosen(99L, x * 7, 64, z * 7, 0));
            assertTrue(WorldForm.chosen(99L, x * 7, 64, z * 7, 100));
            boolean here = WorldForm.chosen(99L, x * 7, 64, z * 7, 50);
            assertEquals(here, WorldForm.chosen(99L, x * 7, 64, z * 7, 50), "same square, same place, same answer");
            if (here) chosen++;
            if (here != WorldForm.chosen(99L, x * 7 + 3, 64, z * 7, 50)) differentNeighbours++;
        }
        assertTrue(chosen > 4500 && chosen < 5500, "about half: " + chosen);
        assertTrue(differentNeighbours > 4000, "neighbours mix: " + differentNeighbours);
        int low = 0;
        for (int x = 0; x < 10_000; x++) if (WorldForm.chosen(5L, x, 70, -x, 20)) low++;
        assertTrue(low > 1700 && low < 2300, "a 20 % share: " + low);
        assertNotEquals(WorldForm.seed(1L, 0, 64, 0), WorldForm.seed(1L, 3, 64, 0));
        assertEquals(WorldForm.seed(1L, 3, 64, 0), WorldForm.seed(1L, 3, 64, 0));
    }

    @Test
    void worldFormsStayInsideTheSizeLimitsAndStandOnTheirSquare() {
        for (TreeSpecies species : TreeSpecies.values()) {
            if (species.sapling == Material.OAK_SAPLING && species != TreeSpecies.OAK) continue;
            for (int width : new int[]{3, 5}) {
                int top = (width == 3 ? GIANT_MAX : COLOSSAL_MAX) + bonus(species, width);
                for (long seed = 0; seed < 6; seed++) {
                    Map<StructurePos, Material> plan = plan(species, width, seed * 7919L + 1);
                    assertEquals(plan, plan(species, width, seed * 7919L + 1), "deterministic");
                    int highest = 0;
                    for (StructurePos pos : plan.keySet()) {
                        assertTrue(pos.y() >= 0 && pos.y() < top, species + " " + width + " y " + pos.y());
                        assertTrue(Math.abs(pos.x() - width / 2) <= 64 && Math.abs(pos.z() - width / 2) <= 64);
                        highest = Math.max(highest, pos.y());
                    }
                    assertTrue(highest >= (width == 3 ? GIANT_MIN : COLOSSAL_MIN) - 4, species + " too low: " + highest);
                    // The mangrove's trunk stands on its arching roots above the square, like its world tree.
                    if (species != TreeSpecies.MANGROVE) for (int x = 0; x < width; x++) for (int z = 0; z < width; z++) for (int y = 0; y < 3; y++) {
                        Material material = plan.get(new StructurePos(x, y, z));
                        assertTrue(material != null && WorldForm.wood(material),
                                species + " " + width + " trunk covers the square at " + x + "," + y + "," + z + ": " + material);
                    }
                    Map<StructurePos, Integer> distances = WorldForm.leafDistances(plan);
                    long leaves = plan.values().stream().filter(WorldForm::leaves).count();
                    assertEquals(leaves, distances.size(), species + " every leaf within 6 blocks of wood");
                    assertTrue(leaves > 300, species + " " + width + " has a crown: " + leaves);
                }
            }
        }
    }

    @Test
    void timberFellsWorldFormsAndRegrowthReplantsTheirSquare() {
        for (TreeSpecies species : TreeSpecies.values()) {
            if (species.sapling == Material.OAK_SAPLING && species != TreeSpecies.OAK) continue;
            for (int width : new int[]{3, 5}) {
                for (long seed = 0; seed < 4; seed++) {
                    Map<StructurePos, Material> plan = plan(species, width, seed * 104729L + 7);
                    Map<StructurePos, Integer> distances = WorldForm.leafDistances(plan);
                    Map<StructurePos, Material> world = new HashMap<>(plan);
                    for (int x = -70; x <= 70; x++) for (int z = -70; z <= 70; z++) world.put(new StructurePos(x, -1, z), Material.GRASS_BLOCK);
                    TimberScanner.View view = (x, y, z) -> {
                        Material material = world.getOrDefault(new StructurePos(x, y, z), Material.AIR);
                        if (WorldForm.leaves(material))
                            return new TimberScanner.Cell(material, null, false, distances.get(new StructurePos(x, y, z)), true);
                        return new TimberScanner.Cell(material, material.name().endsWith("_LOG") ? org.bukkit.Axis.Y : null,
                                false, 7, WorldForm.wood(material) || material == Material.MANGROVE_ROOTS);
                    };
                    int startY = 2; // the trunk foot; the mangrove's trunk starts on its roots higher up
                    while (!WorldForm.wood(world.getOrDefault(new StructurePos(width / 2, startY, width / 2), Material.AIR))) startY++;
                    TimberScanner.Result result = TimberScanner.scan(view, width / 2, startY, width / 2,
                            TimberOptions.Trigger.FIRST_LOG, new TimberScanner.Limits(150_000, 64, 200, 4, true));
                    assertEquals(TimberScanner.Verdict.TREE, result.verdict(), species + " " + width + " seed " + seed);
                    if (species == TreeSpecies.MANGROVE) continue; // lifted trunk: no square at the planting level
                    List<Long> spots = ForestRegrowth.spots(result.logs());
                    assertEquals(width * width, spots.size(), species + " " + width + " regrowth square, seed " + seed);
                    for (long spot : spots) {
                        assertEquals(0, TimberScanner.y(spot));
                        assertTrue(TimberScanner.x(spot) >= 0 && TimberScanner.x(spot) < width
                                && TimberScanner.z(spot) >= 0 && TimberScanner.z(spot) < width, species + " " + width + " seed " + seed + " on the old square: " + TimberScanner.x(spot) + "," + TimberScanner.z(spot));
                    }
                }
            }
        }
    }

    @Test
    void unsupportedSizesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> ScaledWorldTree.plan(TreeSpecies.OAK, 4, 1L, 40, 11));
        assertThrows(IllegalArgumentException.class, () -> ScaledWorldTree.plan(TreeSpecies.OAK, 3, 1L, 8, 11));
        assertThrows(IllegalArgumentException.class, () -> ScaledWorldTree.plan(TreeSpecies.OAK, 3, 1L, 40, 60));
    }
}
