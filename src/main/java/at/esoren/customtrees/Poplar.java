package at.esoren.customtrees;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import java.util.List;
import java.util.Random;
import org.bukkit.Material;

/**
 * Poplar, the tree of Minecraft 26.3, as the tenth species (second 1.52.0 run). It needs two things: the server's poplar
 * blocks and Vystorm Core with the capability {@value #CAPABILITY} (Core 0.74.0, {@code TreeSpecies.POPLAR}). Nothing
 * here names Core's new constant or methods directly, so the plugin still loads and runs on Core 0.73.x: the species is
 * looked up by name and its {@code available()} by reflection; without both, poplar is simply not offered.
 */
final class Poplar {
    static final String CAPABILITY = "tree-poplar";
    /** Poplar leaves in the game's dappled forest weights (orange 240, red 200, yellow 90). */
    static final List<String> LEAVES = List.of("ORANGE_POPLAR_LEAVES", "RED_POPLAR_LEAVES", "YELLOW_POPLAR_LEAVES");
    private static final int[] WEIGHTS = {240, 200, 90};

    private static volatile TreeSpecies species;
    private static volatile boolean resolved;

    private Poplar() {}

    /** Core's poplar species when Core and the server both have poplar, else null. */
    static TreeSpecies species() {
        if (!resolved) {
            TreeSpecies found = null;
            try {
                if (CoreApi.has(CAPABILITY) && PaperCompat.material("POPLAR_SAPLING") != null) {
                    TreeSpecies candidate = TreeSpecies.valueOf("POPLAR");
                    if (available(candidate)) found = candidate;
                }
            } catch (LinkageError | RuntimeException noPoplar) {
                found = null;
            }
            species = found;
            resolved = true;
        }
        return species;
    }

    static boolean available() { return species() != null; }

    static boolean is(TreeSpecies candidate) { return candidate != null && candidate.name().equals("POPLAR"); }

    /**
     * Whether a species can grow on this server: poplar and pale oak only with their blocks (Core 0.74.0 lists every
     * constant on every server and says so through {@code available()}); Core before 0.74.0 has no such method and only
     * the species of its time.
     */
    static boolean available(TreeSpecies candidate) {
        if (candidate == null) return false;
        try {
            Object answer = TreeSpecies.class.getMethod("available").invoke(candidate);
            if (answer instanceof Boolean b) return b;
        } catch (ReflectiveOperationException | RuntimeException olderCore) {
            // Core 0.73.x: no available(); pale oak needs its sapling block
        }
        if (candidate.name().equals("PALE_OAK")) return PaperCompat.material("PALE_OAK_SAPLING") != null;
        return true;
    }

    /** True for the three poplar leaves. */
    static boolean leaves(Material material) { return material != null && LEAVES.contains(material.name()); }

    /** The leaves of one poplar from its seed, weighted like the game's dappled forest; null without poplar blocks. */
    static Material pickLeaves(long seed) {
        int roll = new Random(seed ^ 0x504F504CL).nextInt(240 + 200 + 90);
        for (int i = 0; i < WEIGHTS.length; i++) {
            roll -= WEIGHTS[i];
            if (roll < 0) return PaperCompat.material(LEAVES.get(i));
        }
        return PaperCompat.material(LEAVES.getFirst());
    }
}
