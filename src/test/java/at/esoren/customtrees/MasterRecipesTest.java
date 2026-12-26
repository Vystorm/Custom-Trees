package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MasterRecipesTest {
    @Test void givenTheShippedFile_whenRead_thenEveryMasterParsesWithoutProblems() {
        MasterRecipes all = MasterRecipes.builtIn();
        assertEquals(List.of(), all.problems());
        for (String key : MasterRecipes.KEYS) {
            boolean known = !key.equals("poplar") && (!key.equals("pale_oak") || Material.matchMaterial("pale_oak_sapling") != null);
            assertEquals(known, all.get(key) != null, key + ": masters of blocks this server does not know are left out quietly");
        }
        assertEquals("oak", all.forPlant(Material.OAK_SAPLING).key());
        assertEquals("azalea", all.forPlant(Material.FLOWERING_AZALEA).key());
        assertEquals("crimson_fungus", all.forPlant(Material.CRIMSON_FUNGUS).key());
    }

    @Test void givenExpressions_whenParsed_thenHeightRadiusAndLeafScaleCount() throws Exception {
        var e = MasterRecipe.Expr.parse("0.17H + 14", "p");
        assertEquals(.17 * 255 + 14, e.eval(255, 95), 1e-9);
        assertEquals(95 - 4, MasterRecipe.Expr.parse("R - 4", "p").eval(255, 95), 1e-9);
        assertEquals(4.8 * Math.sqrt(95 / 44.0), MasterRecipe.Expr.parse("4.8S", "p").eval(255, 95), 1e-9);
        var bad = assertThrows(MasterRecipe.RecipeException.class, () -> MasterRecipe.Expr.parse("3X", "masters.oak.pieces[2].reach"));
        assertTrue(bad.getMessage().startsWith("masters.oak.pieces[2].reach"));
    }

    @Test void givenABrokenMaster_whenRead_thenThePathIsNamedAndTheBuiltInIsUsed() throws Exception {
        YamlConfiguration yaml = shipped();
        List<Object> pieces = new ArrayList<>(yaml.getList("masters.oak.pieces"));
        @SuppressWarnings("unchecked") var roots = new java.util.LinkedHashMap<>((java.util.Map<String, Object>) pieces.get(2));
        roots.put("reech", 5);
        pieces.set(2, roots);
        yaml.set("masters.oak.pieces", pieces);
        yaml.set("masters.birch.radius", 5);
        yaml.set("masters.acacia.pieces", List.of(java.util.Map.of("piece", "sky-plates")));
        MasterRecipes read = MasterRecipes.read(yaml, MasterRecipes.builtIn(), k -> true);
        String all = String.join("\n", read.problems());
        assertTrue(all.contains("masters.oak.pieces[2].reech: unknown setting of roots"), all);
        assertTrue(all.contains("masters.birch.radius"), all);
        assertTrue(all.contains("masters.acacia.pieces[0].piece: 'sky-plates' is no piece type"), all);
        assertEquals(MasterRecipes.builtIn().get("oak"), read.get("oak"));
        assertEquals(MasterRecipes.builtIn().get("birch"), read.get("birch"));
        assertEquals(3, read.problems().size(), all);
    }

    @Test void givenNoFile_whenLoaded_thenItIsWrittenWithItsComments(@TempDir File folder) throws Exception {
        List<String> log = new ArrayList<>();
        MasterRecipes read = MasterRecipes.load(Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT, folder, log::add, k -> !k.equals("poplar"));
        assertEquals(List.of(), log);
        String text = Files.readString(new File(folder, MasterRecipes.FILE).toPath());
        assertTrue(text.contains("# Pieces"));
        assertNull(read.get("poplar"));
        Files.writeString(new File(folder, MasterRecipes.FILE).toPath(), "masters:\n  oak: [unclosed\n");
        MasterRecipes broken = MasterRecipes.load(Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT, folder, log::add, k -> true);
        assertTrue(log.getFirst().contains("YAML error"), log.toString());
        assertNotNull(broken.get("oak"));
    }

    @Test void givenAStoredRecipe_whenParsedAgain_thenItBuildsTheSameTree() throws Exception {
        MasterRecipe oak = MasterRecipes.builtIn().get("oak");
        MasterRecipe again = MasterRecipe.fromSource("oak", oak.source());
        var burn = new MasterRunes.Burn(List.of("othala"), false, MasterRunes.RingStyle.ROUGH, false, 0);
        assertArrayEquals(MasterPlan.plan(oak, 5, 200, 10, burn, MasterPlan.Limits.DEFAULT).plan().blocks,
                MasterPlan.plan(again, 5, 200, 10, burn, MasterPlan.Limits.DEFAULT).plan().blocks);
    }

    private static YamlConfiguration shipped() throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        try (var in = MasterRecipes.class.getClassLoader().getResourceAsStream(MasterRecipes.FILE)) {
            y.loadFromString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        return y;
    }
}
