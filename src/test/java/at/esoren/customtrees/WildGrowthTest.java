package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.Random;
import org.bukkit.Material;
import org.bukkit.TreeType;
import org.junit.jupiter.api.Test;

/** Second 1.52.0 run: azalea trees, player growth of wild kinds, azalea replanting. */
class WildGrowthTest {
    @Test void growEventsMapToTheirWildKinds() {
        assertEquals(GeneratedTreeScanner.WildKind.RED_MUSHROOM, WildGrowth.kind(TreeType.RED_MUSHROOM, Material.RED_MUSHROOM));
        assertEquals(GeneratedTreeScanner.WildKind.BROWN_MUSHROOM, WildGrowth.kind(TreeType.BROWN_MUSHROOM, Material.BROWN_MUSHROOM));
        assertEquals(GeneratedTreeScanner.WildKind.CRIMSON_FUNGUS, WildGrowth.kind(TreeType.CRIMSON_FUNGUS, Material.CRIMSON_FUNGUS));
        assertEquals(GeneratedTreeScanner.WildKind.WARPED_FUNGUS, WildGrowth.kind(TreeType.WARPED_FUNGUS, Material.WARPED_FUNGUS));
        assertEquals(GeneratedTreeScanner.WildKind.AZALEA, WildGrowth.kind(TreeType.AZALEA, Material.AZALEA));
        assertEquals(GeneratedTreeScanner.WildKind.AZALEA, WildGrowth.kind(TreeType.AZALEA, Material.FLOWERING_AZALEA));
        // an azalea tree that is not grown from a bush (another plugin's generateTree) and ordinary trees stay as they are
        assertNull(WildGrowth.kind(TreeType.AZALEA, Material.AIR));
        assertNull(WildGrowth.kind(TreeType.TREE, Material.OAK_SAPLING));
        assertNull(WildGrowth.kind(null, Material.AZALEA));
    }

    @Test void azaleaHasThreeVariantsWithFloweringLeavesAndAFloweringBushGrowsMoreFlowers() {
        TreeForms forms = TreeForms.builtIn();
        assertEquals(3, forms.variants("azalea").size());
        int plain = 0, flowering = 0, morePlain = 0, moreFlowering = 0;
        for (TreeForm form : forms.variants("azalea")) {
            assertEquals(Material.OAK_LOG, form.palette().log());
            assertEquals(Material.AZALEA_LEAVES, form.palette().leaves());
            assertEquals(Material.FLOWERING_AZALEA_LEAVES, form.palette().flowering());
            TreeForm rich = WildGrowth.withFlowers(form);
            assertTrue(rich.palette().floweringShare() >= WildGrowth.FLOWERING_BUSH_SHARE);
            for (long seed = 1; seed <= 20; seed++) {
                BlockPlan a = FormGeneratorTest.built(form, seed, 1), b = FormGeneratorTest.built(rich, seed, 1);
                plain += a.count(BlockPlan.Kind.LEAVES); flowering += a.count(BlockPlan.Kind.FLOWERING_LEAVES);
                morePlain += b.count(BlockPlan.Kind.LEAVES); moreFlowering += b.count(BlockPlan.Kind.FLOWERING_LEAVES);
                assertTrue(a.wood() >= 3 && a.wood() <= form.limits().maxLogs());
            }
        }
        double share = flowering / (double) (plain + flowering), richShare = moreFlowering / (double) (morePlain + moreFlowering);
        assertTrue(share > 0.15 && share < 0.4, "wild share " + share);
        assertTrue(richShare > 0.45, "flowering bush share " + richShare);
    }

    @Test void aFelledAzaleaTreeGetsItsBushBackAnOakItsSapling() {
        assertEquals(Material.OAK_SAPLING, TimberReplant.oakOrAzalea(Map.of(Material.OAK_LEAVES, 40)));
        assertEquals(Material.AZALEA, TimberReplant.oakOrAzalea(Map.of(Material.AZALEA_LEAVES, 30, Material.FLOWERING_AZALEA_LEAVES, 8)));
        assertEquals(Material.FLOWERING_AZALEA, TimberReplant.oakOrAzalea(Map.of(Material.AZALEA_LEAVES, 15, Material.FLOWERING_AZALEA_LEAVES, 20)));
        // an oak whose crown touches a few azalea leaves stays an oak
        assertEquals(Material.OAK_SAPLING, TimberReplant.oakOrAzalea(Map.of(Material.OAK_LEAVES, 40, Material.AZALEA_LEAVES, 6)));
        assertEquals(Material.OAK_SAPLING, TimberReplant.oakOrAzalea(Map.of()));
        assertEquals(46, TimberReplant.leafCount(Map.of(Material.OAK_LEAVES, 40, Material.AZALEA_LEAVES, 6, Material.VINE, 3)));
    }

    @Test void theHerbariumHasTheAzaleaTreeAsOneSingleForm() {
        assertEquals(java.util.List.of(Herbarium.Stage.SINGLE), Herbarium.Plant.AZALEA.stages());
        assertFalse(Herbarium.Plant.AZALEA.fungus());
        assertEquals(Herbarium.Plant.AZALEA, Herbarium.Plant.of(Material.FLOWERING_AZALEA));
        assertEquals("azalea", new Herbarium.Suggestion(Herbarium.Plant.AZALEA, Herbarium.Stage.SINGLE).recipe());
        assertTrue(Herbarium.ENTRIES.contains("azalea:single"));
        // chest slots: trees fill the first two rows, fungi stay in their row
        int[] slots = HerbariumFeature.plantSlots(Herbarium.Plant.available());
        Herbarium.Plant[] plants = Herbarium.Plant.available();
        for (int i = 0; i < plants.length; i++) assertEquals(plants[i].fungus(), slots[i] >= 29, plants[i] + " in slot " + slots[i]);
        assertEquals(slots.length, java.util.Arrays.stream(slots).distinct().count());
        new Random(1);
    }
}
