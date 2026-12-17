package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

/**
 * Golden output of the tree generators: fixed species, seeds and sizes must keep giving the same blocks, block for
 * block. A change here is a change of every grown tree; update the hashes only for a wanted look change.
 */
class GoldenTreesTest {
    private static final MasterPlan.Limits LIMITS = new MasterPlan.Limits(750_000, 160, 80);

    private static String sha(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
    }

    private static String scaled(TreeSpecies species, int width, long seed, int height, int radius) throws Exception {
        Map<StructurePos, Material> plan = ScaledWorldTree.plan(species, width, seed, height, radius);
        TreeMap<String, String> sorted = new TreeMap<>();
        plan.forEach((p, m) -> sorted.put(String.format("%05d,%05d,%05d", p.x() + 10000, p.y() + 10000, p.z() + 10000), m.name()));
        StringBuilder all = new StringBuilder();
        sorted.forEach((k, v) -> all.append(k).append('=').append(v).append('\n'));
        return species + "/" + width + "/" + seed + " " + plan.size() + " " + sha(all.toString());
    }

    private static String master(MasterRecipe recipe, long seed, int room) throws Exception {
        var burn = new MasterRunes.Burn(List.of(recipe.rune()), false, MasterRunes.RingStyle.ROUGH, false, Math.PI / 2);
        MasterPlan plan = MasterPlan.plan(recipe, seed, room, 14, burn, LIMITS).plan();
        StringBuilder all = new StringBuilder();
        for (long b : plan.blocks) all.append(b).append('\n');
        return recipe.key() + "/" + seed + "/" + room + " " + plan.size() + " " + sha(all.toString());
    }

    @Test void givenFixedSeedsAndSizes_whenScaledWorldTreesArePlanned_thenEveryBlockStaysAsBefore() throws Exception {
        List<String> got = new ArrayList<>();
        for (TreeSpecies species : TreeSpecies.values()) {
            if (species.sapling == Material.OAK_SAPLING && species != TreeSpecies.OAK) continue; // pale oak/poplar on old servers
            got.add(scaled(species, 10, 4711L, 48, 16));
            got.add(scaled(species, 3, 99L, 30, 9));
            got.add(scaled(species, 5, -12345L, 40, 13));
        }
        assertEquals(EXPECTED_SCALED, sha(String.join("\n", got)), String.join("\n", got));
    }

    @Test void givenFixedSeedsAndRooms_whenMasterTreesArePlanned_thenEveryBlockStaysAsBefore() throws Exception {
        List<String> got = new ArrayList<>();
        for (MasterRecipe recipe : MasterRecipes.builtIn().all().values()) {
            got.add(master(recipe, 7, 255));
            got.add(master(recipe, 1234567L, 192));
        }
        assertEquals(EXPECTED_MASTERS, sha(String.join("\n", got)), String.join("\n", got));
    }

    static final String EXPECTED_SCALED = "c8b749264d0e3f99";
    static final String EXPECTED_MASTERS = "ff881159ab1f208f";
}
