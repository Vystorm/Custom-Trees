package at.esoren.customtrees;

import Vystorm.vystorm_core._advancedMethods.structureGeneratorHandler.TreeSpecies;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

/**
 * Share of the world form per species and size: {@code settings.world-form-percent-by-species.<species>.<giant|colossal>}
 * (species as in {@code dark-oak}, 0 to 100). A species or size without an entry uses the share for its size
 * ({@code settings.giant-world-form-percent}, {@code settings.colossal-world-form-percent}). Built-in entries apply
 * when the config has none: cherry giants 0 (the cherry's world-tree silhouette needs at least the 5x5 square).
 */
record WorldFormShares(int giant, int colossal, Map<TreeSpecies, Integer> giantBySpecies, Map<TreeSpecies, Integer> colossalBySpecies) {
    static final String PATH = "settings.world-form-percent-by-species";
    static final String GIANT = "giant", COLOSSAL = "colossal";

    /** Built-in per-species shares, used for every entry the config does not set. */
    private static final Map<TreeSpecies, Map<String, Integer>> BUILT_IN = Map.of(TreeSpecies.CHERRY, Map.of(GIANT, 0));

    WorldFormShares {
        giantBySpecies = Collections.unmodifiableMap(new EnumMap<>(giantBySpecies));
        colossalBySpecies = Collections.unmodifiableMap(new EnumMap<>(colossalBySpecies));
    }

    /** Share in percent for this species at this size ({@code giant} = 3x3, otherwise 5x5). */
    int percent(TreeSpecies species, boolean giantSize) {
        Integer own = (giantSize ? giantBySpecies : colossalBySpecies).get(species);
        return own != null ? own : giantSize ? giant : colossal;
    }

    /** Config name of a species: lower case with dashes ({@code dark-oak}). */
    static String key(TreeSpecies species) {
        return species.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    static WorldFormShares read(FileConfiguration config, int giant, int colossal) {
        Map<TreeSpecies, Integer> giants = new EnumMap<>(TreeSpecies.class), colossi = new EnumMap<>(TreeSpecies.class);
        for (Map.Entry<TreeSpecies, Map<String, Integer>> entry : BUILT_IN.entrySet()) {
            Integer g = entry.getValue().get(GIANT), c = entry.getValue().get(COLOSSAL);
            if (g != null) giants.put(entry.getKey(), g);
            if (c != null) colossi.put(entry.getKey(), c);
        }
        if (config.contains(PATH)) {
            ConfigurationSection section = config.getConfigurationSection(PATH);
            if (section == null) throw unknown("world-form-percent-by-species");
            for (String name : section.getKeys(false)) {
                TreeSpecies species = species(name);
                String setting = "world-form-percent-by-species." + name;
                ConfigurationSection sizes = section.getConfigurationSection(name);
                if (species == null || sizes == null) throw unknown(setting);
                for (String size : sizes.getKeys(false)) {
                    if (!size.equals(GIANT) && !size.equals(COLOSSAL)) throw unknown(setting + "." + size);
                    Object raw = sizes.get(size);
                    // whole numbers only; the config editor may store 0 as 0.0
                    if (!(raw instanceof Number number) || number.doubleValue() != Math.rint(number.doubleValue())
                            || number.doubleValue() < 0 || number.doubleValue() > 100) {
                        throw new TreeSettingsException("validation.world-form-percent", "setting", setting + "." + size,
                                "min", 0, "max", 100);
                    }
                    (size.equals(GIANT) ? giants : colossi).put(species, number.intValue());
                }
            }
        }
        return new WorldFormShares(giant, colossal, giants, colossi);
    }

    private static TreeSpecies species(String name) {
        for (TreeSpecies species : TreeSpecies.values()) if (key(species).equals(name)) return species;
        return null;
    }

    private static TreeSettingsException unknown(String setting) {
        List<String> names = new ArrayList<>();
        for (TreeSpecies species : TreeSpecies.values()) names.add(key(species));
        return new TreeSettingsException("validation.world-form-species", "setting", setting,
                "species", String.join(", ", names), "sizes", GIANT + ", " + COLOSSAL);
    }
}
