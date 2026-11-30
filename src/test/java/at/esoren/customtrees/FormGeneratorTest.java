package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class FormGeneratorTest {
    static final List<String> NINE = List.of("oak", "birch", "spruce", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak");

    static BlockPlan built(TreeForm form, long seed, int width) {
        BlockPlan plan = FormGenerator.build(form, new Random(seed), 0, 64, 0, width, (x, z) -> 63);
        assertTrue(plan.finish(p -> true, p -> true));
        return plan;
    }

    @Test void everyShippedSpeciesHasTwoOrThreeVariants() {
        TreeForms forms = TreeForms.builtIn();
        assertEquals(List.of(), forms.problems());
        for (String species : NINE) {
            int n = forms.variants(species).size();
            assertTrue(n >= 2 && n <= 3, species + " has " + n + " variants");
        }
        // poplar blocks are unknown to the 1.21 API used by the tests (and to servers before 26.3): left out, no error
        assertFalse(forms.has("poplar"));
    }

    @Test void everyVariantBuildsOneConnectedTreeWithinItsLimitsAndLeavesInDecayRange() {
        for (var e : TreeForms.builtIn().all().entrySet()) for (TreeForm form : e.getValue()) for (int width = 1; width <= 2; width++) for (long seed = 1; seed <= 40; seed++) {
            BlockPlan plan = built(form, seed * 7919, width);
            String what = form.species() + "/" + form.id() + " w" + width + " seed " + seed;
            Set<StructurePos> wood = new HashSet<>();
            int roots = 0, leaves = 0, minX = 0, maxX = 0, minZ = 0, maxZ = 0, maxY = 64;
            for (Map.Entry<StructurePos, BlockPlan.Cell> c : plan.cells.entrySet()) {
                StructurePos p = c.getKey();
                if (c.getValue().wood()) wood.add(p);
                if (c.getValue().kind() == BlockPlan.Kind.ROOT) roots++;
                if (c.getValue().leaves()) assertTrue(c.getValue().distance() >= 1 && c.getValue().distance() <= 6, what + " leaf distance");
                if (c.getValue().crown()) leaves++;
                maxY = Math.max(maxY, p.y());
                assertTrue(Math.abs(p.x()) <= form.limits().maxRadius() + 2 && Math.abs(p.z()) <= form.limits().maxRadius() + 2, what + " radius " + p);
            }
            assertTrue(wood.size() + roots <= form.limits().maxLogs(), what + " logs " + wood.size());
            assertTrue(maxY - 64 < form.limits().maxHeight() + 1, what + " height " + (maxY - 64));
            assertTrue(leaves >= 8, what + " has a crown (" + leaves + ")");
            assertTrue(wood.size() >= 3, what + " is a tree for timber");
            // one wood group (26-neighbourhood), as timber and the tree pass see a tree
            ArrayDeque<StructurePos> q = new ArrayDeque<>();
            Set<StructurePos> seen = new HashSet<>();
            StructurePos start = wood.iterator().next();
            q.add(start); seen.add(start);
            while (!q.isEmpty()) {
                StructurePos p = q.poll();
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                    StructurePos n = p.add(dx, dy, dz);
                    if (wood.contains(n) && seen.add(n)) q.add(n);
                }
            }
            assertEquals(wood.size(), seen.size(), what + " wood is not one piece");
            // roots hang together with the wood (no lonely root pieces in the swamp)
            Set<StructurePos> all = new HashSet<>(wood);
            for (var c : plan.cells.entrySet()) if (c.getValue().kind() == BlockPlan.Kind.ROOT) all.add(c.getKey());
            q.add(start); Set<StructurePos> reach = new HashSet<>(Set.of(start));
            while (!q.isEmpty()) {
                StructurePos p = q.poll();
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                    StructurePos n = p.add(dx, dy, dz);
                    if (all.contains(n) && reach.add(n)) q.add(n);
                }
            }
            assertEquals(all.size(), reach.size(), what + " roots are not attached");
            // cap blocks and shroomlights (no decay) touch the stem through other cap blocks
            Set<StructurePos> capped = new HashSet<>(wood);
            for (var c : plan.cells.entrySet()) if (c.getValue().kind() == BlockPlan.Kind.CAP || c.getValue().kind() == BlockPlan.Kind.LIGHT) capped.add(c.getKey());
            q.add(start); Set<StructurePos> held = new HashSet<>(Set.of(start));
            while (!q.isEmpty()) {
                StructurePos p = q.poll();
                for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                    StructurePos n = p.add(dx, dy, dz);
                    if (capped.contains(n) && held.add(n)) q.add(n);
                }
            }
            assertEquals(capped.size(), held.size(), what + " caps float");
            // what hangs has the crown above it, what rises the crown below it (through its own column)
            for (var c : plan.cells.entrySet()) {
                BlockPlan.Kind k = c.getValue().kind();
                if (k != BlockPlan.Kind.HANGING && k != BlockPlan.Kind.RISING) continue;
                int step = k == BlockPlan.Kind.HANGING ? 1 : -1;
                StructurePos p = c.getKey().add(0, step, 0);
                while (plan.cells.containsKey(p) && plan.cells.get(p).kind() == k) p = p.add(0, step, 0);
                assertTrue(plan.cells.containsKey(p) && plan.cells.get(p).crown(), what + " " + k + " without crown at " + c.getKey());
            }
        }
    }

    /** Second 1.52.0 run: the reworked variants keep their look (crown sizes the owner asked for). */
    @Test void reworkedVariantsHaveRealCrowns() {
        TreeForms forms = TreeForms.builtIn();
        // birch: a crown at least 5 wide and 6 high (it was a 3x4 lump)
        for (String id : List.of("slim-birch", "twin-birch", "weeping-birch")) for (long seed = 1; seed <= 10; seed++) {
            int[] box = crownBox(built(forms.variant("birch", id), seed * 31, 1));
            assertTrue(box[0] >= 5 && box[1] >= 6, id + " seed " + seed + " crown " + box[0] + "x" + box[1]);
        }
        // slender spruce on a 2x2 trunk: whorls at least 6 wide (it was a bare pole)
        for (long seed = 1; seed <= 10; seed++) {
            int[] box = crownBox(built(forms.variant("spruce", "slender-spruce"), seed * 31, 2));
            assertTrue(box[0] >= 6, "slender 2x2 crown " + box[0]);
        }
        // single-trunk broad jungle: a round crown, no umbrella on a pole (leaves in at least 4 layers)
        for (long seed = 1; seed <= 10; seed++) {
            int[] box = crownBox(built(forms.variant("jungle", "broad-jungle"), seed * 31, 1));
            assertTrue(box[1] >= 4, "broad jungle crown height " + box[1]);
        }
        // acacia pads two layers thick, low dark oak with deep domes, tall pale oak with a big crown
        for (long seed = 1; seed <= 10; seed++) {
            assertTrue(crownBox(built(forms.variant("acacia", "leaning-acacia"), seed * 31, 1))[1] >= 2);
            assertTrue(crownBox(built(forms.variant("dark_oak", "low-spread-dark-oak"), seed * 31, 2))[1] >= 4);
            assertTrue(crownBox(built(forms.variant("pale_oak", "tall-pale-oak"), seed * 31, 2))[0] >= 8);
        }
    }

    /** Width (largest x or z extent) and height of the crown cells. */
    static int[] crownBox(BlockPlan plan) {
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE, minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (var c : plan.cells.entrySet()) {
            if (!c.getValue().crown()) continue;
            StructurePos p = c.getKey();
            minX = Math.min(minX, p.x()); maxX = Math.max(maxX, p.x()); minZ = Math.min(minZ, p.z()); maxZ = Math.max(maxZ, p.z());
            minY = Math.min(minY, p.y()); maxY = Math.max(maxY, p.y());
        }
        return new int[] {Math.max(maxX - minX, maxZ - minZ) + 1, maxY - minY + 1};
    }

    @Test void theSameSeedGivesTheSameTreeAndOtherSeedsDiffer() {
        TreeForm oak = TreeForms.builtIn().variant("oak", "broad-old-oak");
        assertEquals(built(oak, 42, 1).cells, built(oak, 42, 1).cells);
        Set<Map<StructurePos, BlockPlan.Cell>> shapes = new HashSet<>();
        for (long seed = 0; seed < 20; seed++) shapes.add(built(oak, seed, 1).cells);
        assertTrue(shapes.size() >= 15, "only " + shapes.size() + " different oaks");
    }

    @Test void hugeMushroomsAndFungiHaveTheirVariantsAndParts() {
        TreeForms forms = TreeForms.builtIn();
        for (String kind : List.of("red_mushroom", "brown_mushroom", "crimson_fungus", "warped_fungus")) {
            int n = forms.variants(kind).size();
            assertTrue(n >= 2 && n <= 3, kind + " has " + n + " variants");
            assertTrue(GeneratedTreeScanner.WildKind.of(kind) != null, kind);
        }
        int lights = 0, weeping = 0, twisting = 0;
        for (String kind : List.of("crimson_fungus", "warped_fungus")) for (TreeForm form : forms.variants(kind)) for (long seed = 1; seed <= 20; seed++) {
            BlockPlan plan = built(form, seed, 1);
            lights += plan.count(BlockPlan.Kind.LIGHT);
            if (kind.equals("crimson_fungus")) weeping += plan.count(BlockPlan.Kind.HANGING);
            else twisting += plan.count(BlockPlan.Kind.RISING);
            assertEquals(0, plan.count(BlockPlan.Kind.LEAVES), "fungi have no leaves");
        }
        assertTrue(lights > 20 && weeping > 20 && twisting > 5, "lights " + lights + " weeping " + weeping + " twisting " + twisting);
        // a red cap closes over the stem: the cell above the stem's top is a cap block
        for (TreeForm form : forms.variants("red_mushroom")) for (long seed = 1; seed <= 10; seed++) {
            BlockPlan plan = built(form, seed, 1);
            StructurePos top = null;
            for (var c : plan.cells.entrySet()) if (c.getValue().wood() && (top == null || c.getKey().y() > top.y())) top = c.getKey();
            BlockPlan.Cell above = plan.cells.get(top.add(0, 1, 0));
            assertTrue(above != null && above.kind() == BlockPlan.Kind.CAP, form.id() + " seed " + seed);
        }
    }

    @Test void everyVariantIsDeterministic() {
        for (var e : TreeForms.builtIn().all().entrySet()) for (TreeForm form : e.getValue()) for (long seed = 1; seed <= 5; seed++)
            assertEquals(built(form, seed, 1).cells, built(form, seed, 1).cells, form.species() + "/" + form.id());
    }

    @Test void limitsAreEnforced() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
                species:
                  oak:
                    palette: {log: oak_log, leaves: oak_leaves}
                    variants:
                      huge:
                        trunk: {height: 30}
                        branches: {count: 12, start: [0.2, 1], length: 12, rise: 0.2, sub: 2}
                        crown:
                          - {shape: blob, anchor: branches, radius: 5, height: 5}
                        limits: {max-logs: 25, max-radius: 4, max-height: 31}
                """);
        TreeForms forms = TreeForms.read(yaml, null);
        assertEquals(List.of(), forms.problems());
        TreeForm huge = forms.variant("oak", "huge");
        for (long seed = 0; seed < 20; seed++) {
            BlockPlan plan = built(huge, seed, 1);
            assertTrue(plan.wood() <= 25);
            for (StructurePos p : plan.cells.keySet()) assertTrue(Math.abs(p.x()) <= 5 && Math.abs(p.z()) <= 5, "radius " + p);
        }
    }

    @Test void validationNamesTheSettingAndFallsBackToTheBuiltInVariant() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
                species:
                  oak:
                    palette: {log: oak_log, leaves: oak_leaves}
                    variants:
                      tall-forest-oak:
                        trunk: {height: [9, 5]}
                        crown: [{shape: blob, radius: 2}]
                        limits: {max-logs: 20, max-radius: 5, max-height: 12}
                      my-oak:
                        trunk: {height: 5}
                        crown: [{shape: ball, radius: 2}]
                        limits: {max-logs: 20, max-radius: 5, max-height: 12}
                      typo-oak:
                        trunk: {height: 5}
                        crwn: [{shape: blob, radius: 2}]
                        limits: {max-logs: 20, max-radius: 5, max-height: 12}
                      ok-oak:
                        weight: 2
                        trunk: {height: 5}
                        crown: [{shape: blob, radius: 2}]
                        limits: {max-logs: 20, max-radius: 5, max-height: 12}
                  birch:
                    palette: {log: birch_lg, leaves: birch_leaves}
                    variants: {}
                """);
        TreeForms forms = TreeForms.read(yaml, TreeForms.builtIn());
        List<String> p = forms.problems();
        assertTrue(p.stream().anyMatch(s -> s.contains("species.oak.variants.tall-forest-oak.trunk.height") && s.contains("min 9 is above max 5") && s.contains("built-in tall-forest-oak is used")), p.toString());
        assertTrue(p.stream().anyMatch(s -> s.contains("crown[1].shape") && s.contains("'ball' is none of")), p.toString());
        assertTrue(p.stream().anyMatch(s -> s.contains("typo-oak.crwn") && s.contains("unknown setting")), p.toString());
        // the broken built-in id came back from the defaults, the user's own good variant is kept, broken own ones are left out
        assertNotNull(forms.variant("oak", "tall-forest-oak"));
        assertNotNull(forms.variant("oak", "ok-oak"));
        assertNull(forms.variant("oak", "my-oak"));
        // an unknown block name reads as a newer block: the species is skipped without an error
        // a misspelt block: reported, the species keeps its built-in forms
        assertTrue(p.stream().anyMatch(s -> s.contains("species.birch.palette.log") && s.contains("birch_lg")), p.toString());
        assertTrue(forms.has("birch"));
    }

    @Test void theFileIsWrittenOnFirstStartAndAYamlErrorKeepsTheBuiltInForms(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        List<String> log = new java.util.ArrayList<>();
        TreeForms first = TreeForms.load(dir.toFile(), log::add);
        assertTrue(java.nio.file.Files.isRegularFile(dir.resolve("forms.yml")));
        assertEquals(List.of(), log);
        assertEquals(TreeForms.builtIn().count(), first.count());
        java.nio.file.Files.writeString(dir.resolve("forms.yml"), "species:\n  oak: [unclosed\n");
        TreeForms broken = TreeForms.load(dir.toFile(), log::add);
        assertEquals(1, log.size());
        assertTrue(log.getFirst().contains("YAML error at line"), log.getFirst());
        assertEquals(TreeForms.builtIn().count(), broken.count());
    }

    @Test void biomeWeightsDecide() {
        TreeForms forms = TreeForms.builtIn();
        int broad = 0;
        Random random = new Random(5);
        for (int i = 0; i < 400; i++) if (forms.pick("oak", "minecraft:plains", random).id().equals("broad-old-oak")) broad++;
        // plains: broad 4, tall 1, low 1 -> about two thirds
        assertTrue(broad > 220 && broad < 320, "broad oaks in plains: " + broad);
    }

    @Test void mangroveStandsOnArchesThatReachTheGround() {
        TreeForm mangrove = TreeForms.builtIn().variant("mangrove", "swamp-mangrove");
        BlockPlan plan = built(mangrove, 3, 1);
        int lowestLog = Integer.MAX_VALUE, rootsOnFloor = 0;
        for (var c : plan.cells.entrySet()) {
            if (c.getValue().wood()) lowestLog = Math.min(lowestLog, c.getKey().y());
            if (c.getValue().kind() == BlockPlan.Kind.ROOT && c.getKey().y() == 64) rootsOnFloor++;
        }
        assertTrue(lowestLog >= 66, "trunk is lifted: " + lowestLog);
        assertTrue(rootsOnFloor >= 3, "arches end on the floor: " + rootsOnFloor);
    }
}
