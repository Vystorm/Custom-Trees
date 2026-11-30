package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import java.util.Map;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

/**
 * Poplar as the tenth species (second 1.52.0 run). The test API (Paper 1.21) has no poplar blocks, like a server before
 * 26.3: everything must stay off without errors; the shapes are checked with Core's oak stand-in materials.
 */
class PoplarTest {
    private static TreeSpecies poplarConstant() {
        for (TreeSpecies s : TreeSpecies.values()) if (s.name().equals("POPLAR")) return s;
        return null;
    }

    @Test void withoutPoplarBlocksNothingOffersPoplar() {
        assertFalse(Poplar.available());
        assertNull(Poplar.species());
        TreeSpecies constant = poplarConstant();
        if (constant != null) {
            // Core 0.74.0: the constant exists everywhere and says it is not available here
            assertTrue(Poplar.is(constant));
            assertFalse(Poplar.available(constant));
        }
        for (Herbarium.Plant plant : Herbarium.Plant.available()) assertNotEquals(Herbarium.Plant.POPLAR, plant);
        assertFalse(Herbarium.ENTRIES.stream().anyMatch(e -> e.startsWith("poplar:")));
        assertFalse(TreeForms.builtIn().has("poplar"), "poplar forms need poplar blocks");
        assertFalse(TreeShaking.lootTables().containsKey("customtrees:shaking/poplar"));
        assertTrue(Poplar.available(TreeSpecies.OAK));
        assertNull(Poplar.pickLeaves(7));
        assertFalse(Poplar.leaves(Material.OAK_LEAVES));
    }

    @Test void theThreeLeafColoursFollowTheDappledForestWeights() {
        assertEquals(java.util.List.of("ORANGE_POPLAR_LEAVES", "RED_POPLAR_LEAVES", "YELLOW_POPLAR_LEAVES"), Poplar.LEAVES);
        // the pick is deterministic per seed (the material itself is null on this API)
        assertEquals(Poplar.pickLeaves(42), Poplar.pickLeaves(42));
    }

    @Test void thePoplarWorldFormIsATallNarrowColumn() {
        TreeSpecies constant = poplarConstant();
        if (constant == null) return; // Core before 0.74.0
        int height = 60, radius = 16;
        Map<StructurePos, Material> plan = ScaledWorldTree.plan(constant, 3, 11L, height, radius);
        int top = 0, wide = 0, leaves = 0;
        for (Map.Entry<StructurePos, Material> e : plan.entrySet()) {
            StructurePos p = e.getKey();
            top = Math.max(top, p.y());
            if (e.getValue().name().endsWith("_LEAVES")) {
                leaves++;
                double d = Math.hypot(p.x() - 1, p.z() - 1);
                if (d > radius * .62) wide++;
            }
        }
        assertTrue(leaves > 200, "a real crown: " + leaves);
        assertTrue(top >= height * .85, "column to near the top: " + top);
        assertTrue(wide <= leaves * .03, "narrow: " + wide + " of " + leaves + " leaves far out");
        // an oak world form of the same size is much wider (the poplar is the narrow one)
        int oakWide = 0, oakLeaves = 0;
        for (Map.Entry<StructurePos, Material> e : ScaledWorldTree.plan(TreeSpecies.OAK, 3, 11L, height, radius).entrySet()) {
            if (!e.getValue().name().endsWith("_LEAVES")) continue;
            oakLeaves++;
            if (Math.hypot(e.getKey().x() - 1, e.getKey().z() - 1) > radius * .62) oakWide++;
        }
        assertTrue(oakWide > oakLeaves * .1, "oak reference " + oakWide + " of " + oakLeaves);
    }

    /** The poplar variants of the shipped forms.yml, with stand-in blocks for this API (as on a 26.3 server they read). */
    @Test void thePoplarWildVariantsBuildProperTrees() throws Exception {
        String text;
        try (var in = PoplarTest.class.getClassLoader().getResourceAsStream("forms.yml")) { text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); }
        String part = text.substring(text.indexOf("  poplar:"));
        for (String[] s : new String[][] {{"yellow_poplar_leaves", "birch_leaves"}, {"red_poplar_leaves", "acacia_leaves"},
                {"orange_poplar_leaves", "jungle_leaves"}, {"poplar_log", "birch_log"}, {"poplar_wood", "birch_wood"}}) part = part.replace(s[0], s[1]);
        org.bukkit.configuration.file.YamlConfiguration yaml = new org.bukkit.configuration.file.YamlConfiguration();
        yaml.loadFromString("species:\n" + part);
        TreeForms forms = TreeForms.read(yaml, null);
        assertEquals(java.util.List.of(), forms.problems());
        assertEquals(3, forms.variants("poplar").size());
        for (TreeForm form : forms.variants("poplar")) for (long seed = 1; seed <= 30; seed++) {
            BlockPlan plan = FormGeneratorTest.built(form, seed * 131, 1);
            String what = form.id() + " seed " + seed;
            java.util.Set<StructurePos> wood = new java.util.HashSet<>();
            int leaves = 0, maxY = 64;
            for (var c : plan.cells.entrySet()) {
                if (c.getValue().wood()) wood.add(c.getKey());
                if (c.getValue().leaves()) { leaves++; assertTrue(c.getValue().distance() >= 1 && c.getValue().distance() <= 6, what); }
                maxY = Math.max(maxY, c.getKey().y());
                assertTrue(Math.abs(c.getKey().x()) <= form.limits().maxRadius() + 2 && Math.abs(c.getKey().z()) <= form.limits().maxRadius() + 2, what);
            }
            assertTrue(wood.size() >= 3 && wood.size() <= form.limits().maxLogs(), what + " wood " + wood.size());
            assertTrue(leaves >= 20, what + " crown " + leaves);
            assertTrue(maxY - 64 < form.limits().maxHeight() + 1, what);
            // a broad crown like the dappled forest's poplars: at least 7 wide and 6 high
            int[] box = FormGeneratorTest.crownBox(plan);
            assertTrue(box[0] >= 7 && box[1] >= 6, what + " crown " + box[0] + "x" + box[1]);
            java.util.ArrayDeque<StructurePos> q = new java.util.ArrayDeque<>();
            java.util.Set<StructurePos> seen = new java.util.HashSet<>();
            StructurePos start = wood.iterator().next();
            q.add(start); seen.add(start);
            while (!q.isEmpty()) {
                StructurePos p = q.poll();
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                    StructurePos nb = p.add(dx, dy, dz);
                    if (wood.contains(nb) && seen.add(nb)) q.add(nb);
                }
            }
            assertEquals(wood.size(), seen.size(), what + " wood in one piece");
            assertEquals(plan.cells, FormGeneratorTest.built(form, seed * 131, 1).cells, what + " deterministic");
        }
    }

    @Test void shakingAPoplarCountsEveryLeafColour() {
        assertTrue(TreeShaking.Species.POPLAR.leaf(Material.OAK_LEAVES) == (TreeShaking.Species.POPLAR.leaves == Material.OAK_LEAVES));
        assertTrue(TreeShaking.Species.OAK.leaf(Material.OAK_LEAVES));
        assertFalse(TreeShaking.Species.OAK.leaf(Material.BIRCH_LEAVES));
        assertNull(TreeShaking.Species.of(Material.STONE));
    }
}
