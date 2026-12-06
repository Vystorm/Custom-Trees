package at.esoren.customtrees;

import static org.junit.jupiter.api.Assertions.assertTrue;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.StructurePos;
import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

/**
 * The world forms keep the silhouette of their species' 10x10 world tree: crown proportion, a bare acacia stem under
 * a flat crown with visible limbs, cherry blossoms in separate clouds. Descriptors from {@link Silhouettes}, measured
 * over several seeds.
 */
class WorldFormSilhouetteTest {
    private static final int GIANT_MIN = 36, GIANT_MAX = 48, GIANT_RADIUS = 11;
    private static final int COLOSSAL_MIN = 52, COLOSSAL_MAX = 68, COLOSSAL_RADIUS = 17;
    private static final int SEEDS = 6;

    private static int bonus(TreeSpecies species, int width) {
        return switch (species) {
            case DARK_OAK -> width == 3 ? 8 : 12;
            case BIRCH, SPRUCE -> width == 3 ? 6 : 8;
            case JUNGLE -> width == 3 ? 12 : 16;
            case MANGROVE, PALE_OAK -> width == 3 ? 6 : 10;
            default -> 0;
        };
    }

    private static long seed(int i) { return i * 6151L + 5003L; }

    private static Map<StructurePos, Material> plan(TreeSpecies species, int width, long seed) {
        return width == 3
                ? WorldForm.plan(species, 3, seed, GIANT_MIN, GIANT_MAX, GIANT_RADIUS, bonus(species, 3))
                : WorldForm.plan(species, 5, seed, COLOSSAL_MIN, COLOSSAL_MAX, COLOSSAL_RADIUS, bonus(species, 5));
    }

    private static boolean skipped(TreeSpecies species) {
        return species.sapling == Material.OAK_SAPLING && species != TreeSpecies.OAK; // pale oak on old servers
    }

    private static final Map<TreeSpecies, Double> WORLD_TREE_RATIO = new EnumMap<>(TreeSpecies.class);

    /** Crown width over height of the species' 10x10 world tree (height 160, radius 44), mean of two seeds. */
    private static double worldTreeRatio(TreeSpecies species) {
        return WORLD_TREE_RATIO.computeIfAbsent(species, s -> {
            double sum = 0;
            for (int i = 0; i < 2; i++) sum += Silhouettes.describe(ScaledWorldTree.plan(s, 10, 77L + i * 1013L, 160, 44)).widthToHeight();
            return sum / 2;
        });
    }

    @Test
    void crownProportionFollowsTheWorldTreeForEverySpeciesAndSize() {
        StringBuilder failures = new StringBuilder();
        for (TreeSpecies species : TreeSpecies.values()) {
            if (skipped(species)) continue;
            double model = worldTreeRatio(species);
            for (int width : new int[]{3, 5}) {
                double sum = 0;
                for (int i = 0; i < SEEDS; i++) sum += Silhouettes.describe(plan(species, width, seed(i))).widthToHeight();
                double mean = sum / SEEDS;
                if (Math.abs(mean - model) > .1)
                    failures.append(String.format(Locale.ROOT, "%n%s %dx%d W/H %.3f, world tree %.3f", species, width, width, mean, model));
            }
        }
        assertTrue(failures.isEmpty(), "crown width/height more than 0.1 away from the world tree:" + failures);
    }

    @Test
    void acaciaKeepsItsBareStemAndVisibleLimbs() {
        for (int width : new int[]{3, 5}) for (int i = 0; i < SEEDS; i++) {
            Silhouettes.Descriptor d = Silhouettes.describe(plan(TreeSpecies.ACACIA, width, seed(i)));
            String at = "acacia " + width + "x" + width + " seed " + i + ": " + d;
            assertTrue(d.bare() >= .6, "bare stem below the lowest leaves, " + at);
            assertTrue(d.visibleWood() >= .4, "visible crown wood, " + at);
        }
    }

    @Test
    void cherryColossusBlossomsInSeparateClouds() {
        for (int i = 0; i < SEEDS; i++) {
            Silhouettes.Descriptor d = Silhouettes.describe(plan(TreeSpecies.CHERRY, 5, seed(i)));
            assertTrue(d.largestCluster() <= .5, "largest leaf cluster, cherry 5x5 seed " + i + ": " + d);
        }
    }

    /**
     * Vanilla leaf decay, counted independently of {@link WorldForm#leafDistances}: a breadth-first walk from every log
     * and wood block through leaves (six sides). Every leaf of every form is reached within six steps, and the distance
     * the plan writes into the leaf is that walk's distance.
     */
    @Test
    void noLeafOfTheSmallerPadsDecays() {
        int[][] faces = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (TreeSpecies species : TreeSpecies.values()) {
            if (skipped(species)) continue;
            for (int width : new int[]{3, 5}) for (int i = 0; i < SEEDS; i++) {
                Map<StructurePos, Material> plan = plan(species, width, seed(i));
                Map<StructurePos, Integer> walk = new java.util.HashMap<>();
                java.util.ArrayDeque<StructurePos> queue = new java.util.ArrayDeque<>();
                for (Map.Entry<StructurePos, Material> e : plan.entrySet())
                    if (WorldForm.wood(e.getValue())) { walk.put(e.getKey(), 0); queue.add(e.getKey()); }
                while (!queue.isEmpty()) {
                    StructurePos at = queue.poll();
                    int next = walk.get(at) + 1;
                    if (next > 6) continue;
                    for (int[] d : faces) {
                        StructurePos n = at.add(d[0], d[1], d[2]);
                        Material m = plan.get(n);
                        if (m != null && WorldForm.leaves(m) && !walk.containsKey(n)) { walk.put(n, next); queue.add(n); }
                    }
                }
                Map<StructurePos, Integer> written = WorldForm.leafDistances(plan);
                for (Map.Entry<StructurePos, Material> e : plan.entrySet()) {
                    if (!WorldForm.leaves(e.getValue())) continue;
                    Integer d = walk.get(e.getKey());
                    String at = species + " " + width + "x" + width + " seed " + i + " leaf " + e.getKey();
                    assertTrue(d != null && d >= 1 && d <= 6, "decays: " + at);
                    org.junit.jupiter.api.Assertions.assertEquals(d, written.get(e.getKey()), "written distance, " + at);
                }
            }
        }
    }

    /** Not a check: prints the descriptor table for the report (mean over the seeds) and the leaves the decay filter trims. */
    @Test
    void descriptorTable() {
        StringBuilder out = new StringBuilder("species|form|H|W/H|bare|visibleWood|largestCluster|leaves|trimmed\n");
        for (TreeSpecies species : TreeSpecies.values()) {
            if (skipped(species)) continue;
            out.append(String.format(Locale.ROOT, "%s|10x10|160|%.3f|-|-|-|-|-%n", species, worldTreeRatio(species)));
            for (int width : new int[]{3, 5}) {
                double[] acc = new double[6];
                long trimmed = 0;
                for (int i = 0; i < SEEDS; i++) {
                    Silhouettes.Descriptor d = Silhouettes.describe(plan(species, width, seed(i)));
                    acc[0] += d.height(); acc[1] += d.widthToHeight(); acc[2] += d.bare(); acc[3] += d.visibleWood();
                    acc[4] += d.largestCluster(); acc[5] += d.leaves();
                    boolean giant = width == 3;
                    WorldForm.Size size = WorldForm.size(species, seed(i), giant ? GIANT_MIN : COLOSSAL_MIN, giant ? GIANT_MAX : COLOSSAL_MAX,
                            giant ? GIANT_RADIUS : COLOSSAL_RADIUS, bonus(species, width));
                    long raw = ScaledWorldTree.plan(species, width, seed(i) * 0x9E3779B97F4A7C15L + 1, size.height(), size.radius())
                            .values().stream().filter(WorldForm::leaves).count();
                    trimmed += raw - d.leaves();
                }
                out.append(String.format(Locale.ROOT, "%s|%dx%d|%.0f|%.3f|%.3f|%.3f|%.3f|%.0f|%d%n", species, width, width,
                        acc[0] / SEEDS, acc[1] / SEEDS, acc[2] / SEEDS, acc[3] / SEEDS, acc[4] / SEEDS, acc[5] / SEEDS, trimmed));
            }
        }
        try {
            java.nio.file.Path file = java.nio.file.Path.of("build", "silhouette-descriptors.txt");
            java.nio.file.Files.createDirectories(file.getParent());
            java.nio.file.Files.writeString(file, out);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
