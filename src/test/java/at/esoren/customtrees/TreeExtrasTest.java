package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import java.util.*;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/**
 * Creaking hearts in pale oaks and cocoa on jungle trees (1.49.0): caps per trunk width, chances, placement rules, the
 * missing block on old servers, the planted switch and the world forms' fixed result per place.
 */
class TreeExtrasTest {
    static final Material PALE = Material.valueOf("PALE_OAK_LOG");
    static final Material HEART = Material.valueOf("CREAKING_HEART");
    static final int[] WIDTHS = {1, 2, 3, 5, 10};

    /** A planned tree on a map: own blocks, sideways logs, everything else air. */
    static final class Plan implements TreeExtras.View {
        final Map<StructurePos, Material> blocks = new LinkedHashMap<>();
        final Set<StructurePos> sideways = new HashSet<>();
        final Map<StructurePos, Material> world = new HashMap<>();

        @Override public Material type(int x, int y, int z) {
            StructurePos pos = new StructurePos(x, y, z);
            Material own = blocks.get(pos);
            return own != null ? own : world.getOrDefault(pos, Material.AIR);
        }

        @Override public boolean own(int x, int y, int z) { return blocks.containsKey(new StructurePos(x, y, z)); }

        @Override public boolean upright(int x, int y, int z) { return !sideways.contains(new StructurePos(x, y, z)); }

        List<StructurePos> positions() { return List.copyOf(blocks.keySet()); }
    }

    /** A square trunk of {@code width} from y 64 up {@code height} blocks, its sapling square at (0, 64, 0). */
    static Plan trunk(Material log, int width, int height) {
        Plan plan = new Plan();
        for (int x = 0; x < width; x++) for (int z = 0; z < width; z++) for (int y = 64; y < 64 + height; y++)
            plan.blocks.put(new StructurePos(x, y, z), log);
        // a small crown so the top is not open air only
        for (int x = -2; x < width + 2; x++) for (int z = -2; z < width + 2; z++)
            plan.blocks.putIfAbsent(new StructurePos(x, 64 + height, z), Material.valueOf(log.name().replace("_LOG", "_LEAVES")));
        return plan;
    }

    static TreeExtras.Trunk square(int width) { return new TreeExtras.Trunk(0, 0, width, 64); }

    static List<StructurePos> hearts(Plan plan, int width, double percent, long seed) {
        return TreeExtras.hearts(plan, plan.positions(), square(width), percent, 0, new Random(seed), HEART);
    }

    @Test void heartsNeverExceedOnePerBlockOfTrunkWidth() {
        assertEquals(List.of(1, 2, 3, 5, 10), Arrays.stream(WIDTHS).map(TreeExtras::heartCap).boxed().toList());
        for (int width : WIDTHS) {
            Plan plan = trunk(PALE, width, 30);
            for (long seed = 0; seed < 300; seed++) {
                for (double percent : new double[]{1, 30, 70, 100}) {
                    assertTrue(hearts(plan, width, percent, seed).size() <= width, width + "x" + width + " at " + percent);
                }
            }
        }
    }

    @Test void chanceHundredGivesExactlyTheCapAndZeroGivesNone() {
        for (int width : WIDTHS) {
            Plan plan = trunk(PALE, width, 30);
            for (long seed = 0; seed < 50; seed++) {
                assertEquals(width, hearts(plan, width, 100, seed).size(), width + "x" + width);
                assertEquals(0, hearts(plan, width, 0, seed).size(), width + "x" + width);
            }
        }
    }

    @Test void onePercentOverManySeededTreesMatchesTheExpectedShare() {
        // 1x1: 20,000 trees, one roll each: 200 expected, a standard deviation of 14.
        Plan single = trunk(PALE, 1, 12);
        int found = 0;
        for (long seed = 0; seed < 20_000; seed++) found += hearts(single, 1, 1.0, seed).size();
        assertTrue(found >= 150 && found <= 250, "single trunks: " + found);
        // 5x5: 4,000 trees, five rolls each: 200 expected.
        Plan colossus = trunk(PALE, 5, 30);
        found = 0;
        int withTwo = 0;
        for (long seed = 0; seed < 4_000; seed++) {
            int n = hearts(colossus, 5, 1.0, seed).size();
            found += n;
            if (n >= 2) withTwo++;
        }
        assertTrue(found >= 150 && found <= 250, "colossi: " + found);
        assertTrue(withTwo < 20, "two hearts in one colossus stay rare at 1 %: " + withTwo);
    }

    @Test void heartsSitInTheTrunkBetweenUprightLogsAboveTheFootWhereTheyCanBeSeen() {
        for (int width : WIDTHS) {
            Plan plan = trunk(PALE, width, 30);
            for (long seed = 0; seed < 40; seed++) {
                List<StructurePos> hearts = hearts(plan, width, 100, seed);
                Set<Integer> heights = new HashSet<>();
                for (StructurePos heart : hearts) {
                    assertTrue(heart.x() >= 0 && heart.x() < width && heart.z() >= 0 && heart.z() < width, "inside the square");
                    assertTrue(heart.y() >= 64 + TreeExtras.HEART_MIN_RISE, "never in the foot rows: " + heart);
                    assertEquals(PALE, plan.type(heart.x(), heart.y() + 1, heart.z()), "log above");
                    assertEquals(PALE, plan.type(heart.x(), heart.y() - 1, heart.z()), "log below");
                    boolean ring = heart.x() == 0 || heart.z() == 0 || heart.x() == width - 1 || heart.z() == width - 1;
                    assertTrue(ring, "on the outer ring of a " + width + "x" + width + " trunk: " + heart);
                    assertTrue(heights.add(heart.y()), "each at its own height");
                    for (StructurePos other : hearts) {
                        if (other != heart && other.x() == heart.x() && other.z() == heart.z())
                            assertTrue(Math.abs(other.y() - heart.y()) >= 2, "never stacked");
                    }
                }
            }
        }
    }

    @Test void onlyUprightOwnPaleOakLogsWithLogsAboveAndBelow() {
        Plan plan = trunk(PALE, 1, 10);
        for (int y = 64; y < 74; y++) plan.sideways.add(new StructurePos(0, y, 0));
        assertTrue(hearts(plan, 1, 100, 1).isEmpty(), "sideways logs (branches, a lying trunk) never");
        Plan foreign = new Plan();
        for (int y = 64; y < 74; y++) foreign.world.put(new StructurePos(0, y, 0), PALE);
        foreign.blocks.put(new StructurePos(0, 80, 0), Material.valueOf("PALE_OAK_LEAVES"));
        assertTrue(TreeExtras.hearts(foreign, List.of(new StructurePos(0, 68, 0)), square(1), 100, 0, new Random(1), HEART).isEmpty(),
                "logs of another tree or a build never");
        Plan oak = trunk(Material.OAK_LOG, 1, 10);
        assertTrue(hearts(oak, 1, 100, 1).isEmpty(), "only pale oak");
        Plan shortTrunk = trunk(PALE, 1, 3); // rows 64, 65, 66: 66 has no log above
        assertTrue(hearts(shortTrunk, 1, 100, 1).isEmpty(), "a stump too short for a heart above the foot rows");
        Plan bark = trunk(Material.valueOf("PALE_OAK_WOOD"), 1, 10);
        assertEquals(1, hearts(bark, 1, 100, 1).size(), "pale oak wood counts as trunk (vanilla's pale oak log tag)");
    }

    @Test void theInnerColumnsOfAWideTrunkAreNeverUsed() {
        Plan plan = trunk(PALE, 3, 40);
        Set<StructurePos> used = new HashSet<>();
        for (long seed = 0; seed < 400; seed++) used.addAll(hearts(plan, 3, 100, seed));
        assertFalse(used.stream().anyMatch(p -> p.x() == 1 && p.z() == 1), "the hidden middle column");
        assertTrue(used.stream().map(p -> p.x() * 10 + p.z()).distinct().count() == 8, "every outer column is used: " + used.size());
    }

    @Test void withoutTheBlockOnTheServerThereAreNoHeartsAndNoError() {
        Plan plan = trunk(PALE, 2, 20);
        assertTrue(TreeExtras.hearts(plan, plan.positions(), square(2), 100, 2, new Random(4), null).isEmpty());
        if (PaperCompat.CREAKING_HEART != null) return; // the decorate path below runs on the 1.20.6 API (PaperCompatTest)
        TreeExtras.Options all = new TreeExtras.Options(true, true, 100, 100, true, 20, 4);
        assertTrue(TreeExtras.decorate(plan, plan.positions(), square(2), PALE, true, all, new Random(4), 1, failingWriter())
                .hearts().isEmpty());
    }

    @Test void aTreeThatAlreadyHasAHeartGetsNoOther() {
        Plan plan = trunk(PALE, 1, 12);
        plan.blocks.put(new StructurePos(0, 70, 0), HEART);
        TreeExtras.Options all = new TreeExtras.Options(true, true, 100, 100, true, 20, 4);
        TreeExtras.Placed placed = TreeExtras.decorate(plan, plan.positions(), square(1), PALE, true, all, new Random(1), 0,
                failingWriter());
        assertTrue(placed.hearts().isEmpty());
    }

    @Test void vanillaHeartsOfAReplacedTreeAreKeptEvenAtZeroPercent() {
        Plan plan = trunk(PALE, 1, 12);
        assertEquals(1, TreeExtras.hearts(plan, plan.positions(), square(1), 0, 3, new Random(2), HEART).size(),
                "kept, but never more than the cap");
    }

    @Test void thePlantedSwitchAndTheTwoChancesComeFromTheConfig() {
        YamlConfiguration yaml = new YamlConfiguration();
        TreeExtras.Options defaults = TreeSettings.load(yaml).extras();
        assertEquals(TreeExtras.Options.DEFAULTS, defaults, "an old config without the keys");
        assertEquals(1.0, defaults.heartPercent(true));
        assertEquals(1.0, defaults.heartPercent(false));
        yaml.set("settings.pale-oak-hearts-in-planted-trees", false);
        yaml.set("settings.pale-oak-heart-generated-percent", 2.5);
        TreeExtras.Options noPlanted = TreeSettings.load(yaml).extras();
        assertEquals(0.0, noPlanted.heartPercent(true), "planted trees get none");
        assertEquals(2.5, noPlanted.heartPercent(false), "trees in new chunks keep theirs");
        yaml.set("settings.pale-oak-hearts", false);
        assertEquals(0.0, TreeSettings.load(yaml).extras().heartPercent(false), "the feature switch turns both off");
        yaml.set("settings.pale-oak-hearts", true);
        yaml.set("settings.pale-oak-heart-planted-percent", 100.5);
        assertThrows(TreeSettingsException.class, () -> TreeSettings.load(yaml));
        yaml.set("settings.pale-oak-heart-planted-percent", 0.25);
        yaml.set("settings.jungle-cocoa-percent", -1);
        assertThrows(TreeSettingsException.class, () -> TreeSettings.load(yaml));
        yaml.set("settings.jungle-cocoa-percent", 20);
        yaml.set("settings.jungle-cocoa-max-per-width", 0);
        assertThrows(TreeSettingsException.class, () -> TreeSettings.load(yaml));
        YamlConfiguration packaged = YamlConfiguration.loadConfiguration(new java.io.File("src/main/resources/config.yml"));
        var shipped = TreeSettings.load(packaged).extras();
        assertEquals(0.0, shipped.heartPercent(true), "new installations leave planted hearts off");
        assertEquals(defaults.heartPercent(false), shipped.heartPercent(false), "wild trees keep the previous rate");
    }

    @Test void plantedSwitchOffKeepsPlantedPaleOaksWithoutHearts() {
        Plan plan = trunk(PALE, 2, 20);
        TreeExtras.Options options = new TreeExtras.Options(true, false, 100, 100, true, 20, 4);
        assertTrue(TreeExtras.decorate(plan, plan.positions(), square(2), PALE, true, options, new Random(3), 0, failingWriter())
                .hearts().isEmpty());
    }

    // ------------------------------------------------------------------ cocoa

    static List<TreeExtras.Pod> cocoa(Plan plan, int width, double percent, int perWidth, long seed) {
        return TreeExtras.cocoa(plan, plan.positions(), square(width), percent, perWidth, new Random(seed), Material.COCOA);
    }

    @Test void cocoaHangsOnFreeSidesOfJungleLogsFacingTheLog() {
        for (int width : WIDTHS) {
            Plan plan = trunk(Material.JUNGLE_LOG, width, 25);
            plan.world.put(new StructurePos(-1, 64, 0), Material.STONE); // a blocked side
            int total = 0;
            for (long seed = 0; seed < 200; seed++) {
                List<TreeExtras.Pod> pods = cocoa(plan, width, 100, 4, seed);
                assertTrue(pods.size() <= TreeExtras.cocoaCap(width, 4), "cap " + width);
                Set<StructurePos> seen = new HashSet<>();
                for (TreeExtras.Pod pod : pods) {
                    StructurePos at = pod.pos();
                    assertTrue(seen.add(at), "one pod per place");
                    assertEquals(Material.AIR, plan.type(at.x(), at.y(), at.z()), "only in air (the stone side stays empty)");
                    StructurePos log = at.add(pod.towardLog().getModX(), 0, pod.towardLog().getModZ());
                    assertEquals(Material.JUNGLE_LOG, plan.type(log.x(), log.y(), log.z()), "facing the log it hangs on");
                    assertTrue(List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST).contains(pod.towardLog()));
                    assertTrue(pod.age() >= 0 && pod.age() <= 2, "age 0 to 2");
                    assertTrue(at.y() >= 64 && at.y() <= 64 + 1 + width, "on the lower trunk");
                }
                total += pods.size();
            }
            assertTrue(total > 0, "some pods at 100 % for " + width);
        }
    }

    @Test void podsMayTakeTheTreesOwnTrunkVinesButNeverForeignBlocks() {
        Plan plan = trunk(Material.JUNGLE_LOG, 1, 8);
        for (int y = 64; y <= 66; y++) for (BlockFace side : new BlockFace[]{BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST})
            plan.blocks.put(new StructurePos(side.getModX(), y, side.getModZ()), Material.VINE);        int onVines = 0;
        for (long seed = 0; seed < 100; seed++) onVines += cocoa(plan, 1, 100, 4, seed).size();
        assertTrue(onVines > 0, "the shape's vines do not keep every pod off the trunk");
        Plan foreign = trunk(Material.JUNGLE_LOG, 1, 8);
        for (int y = 64; y <= 66; y++) for (BlockFace side : new BlockFace[]{BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST})
            foreign.world.put(new StructurePos(side.getModX(), y, side.getModZ()), Material.VINE);
        for (long seed = 0; seed < 100; seed++) assertTrue(cocoa(foreign, 1, 100, 4, seed).isEmpty(), "a vine that is not the tree's own stays");
    }

    @Test void aRootFlareDoesNotPullEveryPodToTheGround() {
        Plan plan = trunk(Material.JUNGLE_LOG, 5, 30);
        for (int x = -3; x < 8; x++) for (int z = -3; z < 8; z++) plan.blocks.putIfAbsent(new StructurePos(x, 64, z), Material.JUNGLE_WOOD);
        Set<Integer> rows = new HashSet<>();
        for (long seed = 0; seed < 50; seed++) for (TreeExtras.Pod pod : cocoa(plan, 5, 100, 4, seed)) rows.add(pod.pos().y());
        assertTrue(rows.size() >= 4, "pods on several rows of the lower trunk: " + rows);
    }

    @Test void cocoaCapAndChanceZero() {
        Plan plan = trunk(Material.JUNGLE_LOG, 5, 25);
        for (long seed = 0; seed < 100; seed++) {
            assertTrue(cocoa(plan, 5, 100, 1, seed).size() <= 5);
            assertTrue(cocoa(plan, 5, 0, 4, seed).isEmpty());
        }
        assertTrue(cocoa(trunk(PALE, 1, 10), 1, 100, 4, 1).isEmpty(), "only jungle trees");
        assertTrue(TreeExtras.cocoa(plan, plan.positions(), square(5), 100, 4, new Random(1), null).isEmpty());
    }

    @Test void aboutOneJungleTreeInFiveCarriesCocoaByDefault() {
        Plan plan = trunk(Material.JUNGLE_LOG, 1, 8);
        int with = 0;
        for (long seed = 0; seed < 5_000; seed++) if (!cocoa(plan, 1, TreeExtras.DEFAULT_COCOA_PERCENT, 4, seed).isEmpty()) with++;
        // 20 % of the trees roll cocoa; a tree with cocoa still has no pod in (3/4)^12 = 3 % of the cases.
        assertTrue(with > 850 && with < 1100, "trees with cocoa: " + with);
    }

    @Test void theShapesOwnCocoaIsTakenOutSoPodsNeverDouble() {
        Plan plan = trunk(Material.JUNGLE_LOG, 1, 8);
        StructurePos coreCocoa = new StructurePos(1, 65, 0);
        plan.blocks.put(coreCocoa, Material.COCOA);
        List<StructurePos> cleared = new ArrayList<>();
        TreeExtras.Options none = new TreeExtras.Options(true, true, 1, 1, true, 0, 4);
        TreeExtras.decorate(plan, plan.positions(), square(1), Material.JUNGLE_LOG, true, none, new Random(1), 0,
                new TreeExtras.Writer() {
                    @Override public void put(StructurePos pos, org.bukkit.block.data.BlockData data) { fail("no pods at 0 %"); }
                    @Override public void clear(StructurePos pos) { cleared.add(pos); plan.blocks.remove(pos); }
                });
        assertEquals(List.of(coreCocoa), cleared);
        TreeExtras.Options off = new TreeExtras.Options(true, true, 1, 1, false, 100, 4);
        plan.blocks.put(coreCocoa, Material.COCOA);
        TreeExtras.decorate(plan, plan.positions(), square(1), Material.JUNGLE_LOG, true, off, new Random(1), 0, failingWriter());
        assertEquals(Material.COCOA, plan.blocks.get(coreCocoa), "switched off: the shape's cocoa stays as in 1.48");
    }

    // ------------------------------------------------------------------ world forms

    @Test void worldFormsGetTheSameHeartsAtTheSamePlace() {
        for (int width : new int[]{3, 5}) {
            long shape = WorldForm.seed(8_765_432_109L, 120, 64, -40);
            Map<StructurePos, Material> form = WorldForm.plan(TreeSpecies.PALE_OAK, width, shape, 36, 48, 11, 0);
            Plan plan = new Plan();
            form.forEach((rel, material) -> plan.blocks.put(rel.add(0, 64, 0), material));
            List<StructurePos> first = TreeExtras.hearts(plan, plan.positions(), square(width), 100, 0,
                    new Random(TreeExtras.seed(shape)), HEART);
            List<StructurePos> again = TreeExtras.hearts(plan, plan.positions(), square(width), 100, 0,
                    new Random(TreeExtras.seed(shape)), HEART);
            assertEquals(first, again, "same square, same place, same hearts");
            assertEquals(width, first.size(), "a " + width + "x" + width + " world form at 100 %");
            for (StructurePos heart : first) assertTrue(TreeExtras.heartSpot(plan, square(width), heart));
        }
    }

    @Test void growthClassesMapToTrunkWidths() {
        assertEquals(1, GiantSaplingListener.trunkWidth(CoalGrowthCosts.GrowthClass.NORMAL, 1));
        assertEquals(0, GiantSaplingListener.trunkWidth(CoalGrowthCosts.GrowthClass.NORMAL, 3), "a shrub has no trunk");
        assertEquals(2, GiantSaplingListener.trunkWidth(CoalGrowthCosts.GrowthClass.MEDIUM, 4));
        assertEquals(3, GiantSaplingListener.trunkWidth(CoalGrowthCosts.GrowthClass.GIANT, 9));
        assertEquals(5, GiantSaplingListener.trunkWidth(CoalGrowthCosts.GrowthClass.COLOSSAL, 25));
        assertEquals(0, GiantSaplingListener.trunkWidth(CoalGrowthCosts.GrowthClass.HEDGE, 6));
    }

    @Test void heartsAreUprightNaturalAndDormantLikeVanillasTreeHearts() {
        Material material = org.mockito.Mockito.mock(Material.class);
        org.bukkit.block.data.type.CreakingHeart data = org.mockito.Mockito.mock(org.bukkit.block.data.type.CreakingHeart.class);
        org.mockito.Mockito.when(material.createBlockData()).thenReturn(data);
        PaperCompat.Hearts hearts = PaperCompat.selectHearts(true);
        assertEquals("ModernHearts", hearts.getClass().getSimpleName());
        assertSame(data, hearts.heart(material));
        org.mockito.Mockito.verify(data).setAxis(org.bukkit.Axis.Y);
        org.mockito.Mockito.verify(data).setNatural(true);
        org.mockito.Mockito.verify(data).setCreakingHeartState(org.bukkit.block.data.type.CreakingHeart.State.DORMANT);
    }

    static TreeExtras.Writer failingWriter() {
        return new TreeExtras.Writer() {
            @Override public void put(StructurePos pos, org.bukkit.block.data.BlockData data) { fail("nothing written: " + pos); }
            @Override public void clear(StructurePos pos) { fail("nothing cleared: " + pos); }
        };
    }
}
