package at.esoren.customtrees;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Forest mix (1.51.0): which trees of a new chunk stay as the world generator made them. Per biome group a share of the
 * generator's own trees is kept ({@code vanilla-percent}); the rest is replaced as before, with the global or biome
 * profile {@code replacement-chance} applied to it. {@code min-spacing} spreads the replaced trees: no two replaced
 * trees closer than that many blocks (horizontally), the tree in between stays vanilla. Immutable; pure decisions.
 */
record ForestMix(boolean enabled, boolean naturalForms, Group fallback, Map<String, Group> byBiome, List<String> problems) {
    static final int MAX_SPACING = 32;
    static final ForestMix OFF = new ForestMix(false, false, new Group("default", 0, 0), Map.of(), List.of());

    ForestMix {
        byBiome = Collections.unmodifiableMap(new LinkedHashMap<>(byBiome));
        problems = List.copyOf(problems);
    }

    /** One biome group: share of vanilla trees kept (0..100) and the least distance between replaced trees (0 = none). */
    record Group(String id, double vanillaPercent, int minSpacing) {
    }

    Group group(String biomeKey) {
        Group group = biomeKey == null ? null : byBiome.get(biomeKey);
        return group != null ? group : fallback;
    }

    /** Share of the generator's trees of this biome that are replaced, before spacing. */
    double replacedShare(String biomeKey, double replacementChance) {
        if (!enabled) return replacementChance;
        return share(group(biomeKey).vanillaPercent(), replacementChance);
    }

    static double share(double vanillaPercent, double replacementChance) {
        return Math.max(0, Math.min(1, (1.0 - vanillaPercent / 100.0) * replacementChance));
    }

    int spacing(String biomeKey) {
        return enabled ? group(biomeKey).minSpacing() : 0;
    }

    /** {@code forest-mix} of config.yml; a missing section is the mix switched off (behaviour before 1.51.0). */
    static ForestMix load(ConfigurationSection config, Predicate<String> knownBiome, boolean switchOn) {
        ConfigurationSection root = config == null ? null : config.getConfigurationSection("forest-mix");
        if (root == null) return OFF;
        List<String> problems = new ArrayList<>();
        Group fallback = new Group("default", percent(root, "vanilla-percent", 0, "forest-mix", problems),
                spacing(root, "min-spacing", "forest-mix", problems));
        Map<String, Group> byBiome = new LinkedHashMap<>();
        ConfigurationSection groups = root.getConfigurationSection("groups");
        if (groups != null) {
            for (String id : groups.getKeys(false)) {
                ConfigurationSection g = groups.getConfigurationSection(id);
                if (g == null) { problems.add("forest-mix.groups." + id + " is not a section"); continue; }
                Group group = new Group(id, percent(g, "vanilla-percent", fallback.vanillaPercent(), "forest-mix.groups." + id, problems),
                        spacing(g, "min-spacing", "forest-mix.groups." + id, problems));
                for (String biome : g.getStringList("biomes")) {
                    if (!knownBiome.test(biome)) {
                        // biomes of newer game versions (dappled forest, 26.3) are skipped quietly on older servers
                        if (!NEWER_BIOMES.contains(biome.toLowerCase(java.util.Locale.ROOT))) problems.add("forest-mix.groups." + id + ": unknown biome " + biome);
                        continue;
                    }
                    if (byBiome.putIfAbsent(biome, group) != null) problems.add("forest-mix.groups." + id + ": " + biome + " is already in another group");
                }
            }
        }
        return new ForestMix(switchOn && root.getBoolean("enabled", true), root.getBoolean("natural-forms", true), fallback, byBiome, problems);
    }

    /** Biomes of newer Minecraft versions than the oldest supported one; unknown there without a warning. */
    static final java.util.Set<String> NEWER_BIOMES = java.util.Set.of("minecraft:dappled_forest", "dappled_forest", "minecraft:pale_garden", "pale_garden");

    private static double percent(ConfigurationSection s, String key, double fallback, String where, List<String> problems) {
        if (!s.isSet(key)) return fallback;
        double value = s.getDouble(key, fallback);
        if (!(s.get(key) instanceof Number) || value < 0 || value > 100) {
            problems.add(where + "." + key + " must be a number from 0 to 100");
            return Math.max(0, Math.min(100, value));
        }
        return value;
    }

    private static int spacing(ConfigurationSection s, String key, String where, List<String> problems) {
        int value = s.getInt(key, 0);
        if (s.isSet(key) && (!(s.get(key) instanceof Number) || value < 0 || value > MAX_SPACING)) {
            problems.add(where + "." + key + " must be a whole number from 0 to " + MAX_SPACING);
        }
        return Math.max(0, Math.min(MAX_SPACING, value));
    }

    /** A tree the mix chose for replacement: its base column, its roll (lower = earlier) and the spacing of its biome. */
    record Candidate(int x, int z, double roll, int spacing) {
    }

    /**
     * Spreads chosen trees: in roll order (lowest first, so the result does not depend on scan order) a tree is
     * replaced only when no tree replaced before it (in {@code taken}, which also holds trees of neighbour chunks
     * replaced earlier) is closer than its spacing. Returns the indices of the candidates that stay replaced; their
     * positions are appended to {@code taken}.
     */
    static List<Integer> spread(List<Candidate> candidates, List<int[]> taken) {
        Integer[] order = new Integer[candidates.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> Double.compare(candidates.get(a).roll(), candidates.get(b).roll()));
        List<Integer> kept = new ArrayList<>();
        for (int index : order) {
            Candidate c = candidates.get(index);
            if (c.spacing() > 0 && tooClose(c, taken)) continue;
            taken.add(new int[] {c.x(), c.z()});
            kept.add(index);
        }
        Collections.sort(kept);
        return kept;
    }

    private static boolean tooClose(Candidate c, List<int[]> taken) {
        long limit = (long) c.spacing() * c.spacing();
        for (int[] p : taken) {
            long dx = p[0] - c.x(), dz = p[1] - c.z();
            if (dx * dx + dz * dz < limit) return true;
        }
        return false;
    }
}
