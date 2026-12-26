package at.esoren.customtrees;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * The master trees of {@code masters.yml} (1.53.0), read on start and on {@code /customtrees reload}. The file is
 * written from the jar on first start. A broken master falls back to its built-in default (one log line naming the
 * setting at fault); a master whose blocks this server does not know (poplar before 26.3, pale oak before 1.21.4) is
 * left out quietly.
 */
final class MasterRecipes {
    static final String FILE = "masters.yml";
    /** The fifteen masters in menu order. */
    static final List<String> KEYS = List.of("oak", "spruce", "birch", "jungle", "acacia", "dark_oak", "mangrove", "cherry", "pale_oak",
            "poplar", "azalea", "red_mushroom", "brown_mushroom", "crimson_fungus", "warped_fungus");

    private final Map<String, MasterRecipe> recipes;
    private final List<String> problems;

    private MasterRecipes(Map<String, MasterRecipe> recipes, List<String> problems) {
        this.recipes = recipes;
        this.problems = problems;
    }

    static final MasterRecipes EMPTY = new MasterRecipes(Map.of(), List.of());
    private static volatile MasterRecipes builtIn;

    static MasterRecipes builtIn() {
        MasterRecipes b = builtIn;
        if (b == null) {
            YamlConfiguration yaml = new YamlConfiguration();
            try (InputStream in = MasterRecipes.class.getClassLoader().getResourceAsStream(FILE)) {
                if (in == null) throw new IllegalStateException(FILE + " missing in the jar");
                yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            } catch (IOException | InvalidConfigurationException failure) {
                throw new IllegalStateException("built-in " + FILE + " unreadable: " + failure.getMessage(), failure);
            }
            b = read(yaml, null, key -> true);
            builtIn = b;
        }
        return b;
    }

    /** Reads the server's file (written from the jar when missing); {@code available} says which keys this server has. */
    static MasterRecipes load(Vystorm.vystorm_core.config.YamlFilesInterface yamlFiles, File folder, Consumer<String> log, Predicate<String> available) {
        File file = new File(folder, FILE);
        if (!file.isFile()) {
            try (InputStream in = MasterRecipes.class.getClassLoader().getResourceAsStream(FILE)) {
                if (in != null) { folder.mkdirs(); java.nio.file.Files.copy(in, file.toPath()); }
            } catch (IOException failure) {
                log.accept(FILE + " could not be written (" + failure.getMessage() + "); the built-in master trees are used.");
                return filter(builtIn(), available);
            }
        }
        String syntax = yamlFiles.problem(file);
        if (syntax != null) {
            log.accept(FILE + " has a YAML error at " + syntax + ". The built-in master trees are used until it is fixed.");
            return filter(builtIn(), available);
        }
        MasterRecipes read = read(YamlConfiguration.loadConfiguration(file), builtIn(), available);
        for (String problem : read.problems) log.accept(problem);
        return read;
    }

    private static MasterRecipes filter(MasterRecipes all, Predicate<String> available) {
        Map<String, MasterRecipe> out = new LinkedHashMap<>();
        all.recipes.forEach((k, v) -> { if (available.test(k)) out.put(k, v); });
        return new MasterRecipes(Collections.unmodifiableMap(out), List.of());
    }

    static MasterRecipes read(ConfigurationSection yaml, MasterRecipes fallback, Predicate<String> available) {
        Map<String, MasterRecipe> out = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        ConfigurationSection all = yaml.getConfigurationSection("masters");
        if (all == null) {
            problems.add(FILE + ": no 'masters' section; the built-in master trees are used.");
            return fallback == null ? new MasterRecipes(Map.of(), problems) : new MasterRecipes(filter(fallback, available).recipes, problems);
        }
        for (String key : KEYS) {
            if (!available.test(key)) continue;
            ConfigurationSection s = all.getConfigurationSection(key);
            MasterRecipe known = fallback == null ? null : fallback.recipes.get(key);
            if (s == null) {
                if (known != null) { out.put(key, known); problems.add(FILE + ": masters." + key + " is missing; the built-in " + key + " is used."); }
                continue;
            }
            try {
                out.put(key, MasterRecipe.parse(key, s, "masters." + key));
            } catch (MasterRecipe.UnknownBlock newer) {
                // a block this server does not have: the master is not offered here
            } catch (MasterRecipe.RecipeException broken) {
                problems.add(FILE + ": " + broken.getMessage() + (known != null ? "; the built-in " + key + " is used." : "; the master is left out."));
                if (known != null) out.put(key, known);
            }
        }
        for (String key : all.getKeys(false))
            if (!KEYS.contains(key)) problems.add(FILE + ": masters." + key + " is no master tree (known: " + String.join(", ", KEYS) + "); ignored.");
        return new MasterRecipes(Collections.unmodifiableMap(out), List.copyOf(problems));
    }

    List<String> problems() { return problems; }
    MasterRecipe get(String key) { return recipes.get(key); }
    Map<String, MasterRecipe> all() { return recipes; }

    /** The master grown from a square of {@code plant}, or null. */
    MasterRecipe forPlant(Material plant) {
        for (MasterRecipe r : recipes.values()) if (r.plant(plant)) return r;
        return null;
    }
}
