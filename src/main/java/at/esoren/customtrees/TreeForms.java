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
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * The wild tree forms of {@code forms.yml} (1.52.0): every species' variants with weights, read and checked on start
 * and on {@code /customtrees reload}. A broken variant falls back to the built-in default of the same id (one log line
 * each); a variant whose blocks this server does not know (poplar before 26.3) is left out quietly.
 */
final class TreeForms {
    static final String FILE = "forms.yml";

    /** Species keys that have forms, in file order; each with its variants. */
    private final Map<String, List<TreeForm>> species;
    private final List<String> problems;

    private TreeForms(Map<String, List<TreeForm>> species, List<String> problems) {
        this.species = species;
        this.problems = problems;
    }

    static final TreeForms EMPTY = new TreeForms(Map.of(), List.of());

    private static volatile TreeForms builtIn;

    /** The forms shipped in the jar (parsed once). */
    static TreeForms builtIn() {
        TreeForms b = builtIn;
        if (b == null) {
            YamlConfiguration yaml = new YamlConfiguration();
            try (InputStream in = TreeForms.class.getClassLoader().getResourceAsStream(FILE)) {
                if (in == null) throw new IllegalStateException(FILE + " missing in the jar");
                yaml.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            } catch (IOException | InvalidConfigurationException failure) {
                throw new IllegalStateException("built-in " + FILE + " unreadable: " + failure.getMessage(), failure);
            }
            b = read(yaml, null);
            builtIn = b;
        }
        return b;
    }

    /**
     * Reads the server's {@code forms.yml} (written from the jar when missing). A YAML syntax error keeps the built-in
     * forms and reports the line; {@code log} gets one line per problem.
     */
    static TreeForms load(Vystorm.vystorm_core.config.YamlFilesInterface yamlFiles, File folder, Consumer<String> log) {
        File file = new File(folder, FILE);
        if (!file.isFile()) {
            try (InputStream in = TreeForms.class.getClassLoader().getResourceAsStream(FILE)) {
                if (in != null) { folder.mkdirs(); java.nio.file.Files.copy(in, file.toPath()); }
            } catch (IOException failure) {
                log.accept(FILE + " could not be written (" + failure.getMessage() + "); the built-in forms are used.");
                return builtIn();
            }
        }
        String syntax = yamlFiles.problem(file);
        if (syntax != null) {
            log.accept(FILE + " has a YAML error at " + syntax + ". The built-in forms are used until it is fixed.");
            return builtIn();
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        TreeForms forms = read(yaml, builtIn());
        for (String problem : forms.problems) log.accept(problem);
        return forms;
    }

    /** Parses a forms file; {@code fallback} (null for the built-in file itself) supplies defaults for broken variants. */
    static TreeForms read(ConfigurationSection yaml, TreeForms fallback) {
        Map<String, List<TreeForm>> out = new LinkedHashMap<>();
        List<String> problems = new ArrayList<>();
        ConfigurationSection all = yaml.getConfigurationSection("species");
        if (all == null) {
            problems.add(FILE + ": no 'species' section; the built-in forms are used.");
            return fallback == null ? new TreeForms(Map.of(), problems) : new TreeForms(fallback.species, problems);
        }
        for (String key : all.getKeys(false)) {
            String sp = key.toLowerCase(Locale.ROOT);
            ConfigurationSection s = all.getConfigurationSection(key);
            if (s == null) { problems.add(FILE + ": species." + key + " must be a section."); continue; }
            TreeForm.Palette palette = null;
            try {
                if (s.isConfigurationSection("palette")) palette = TreeForm.palette(s.getConfigurationSection("palette"), "species." + key + ".palette", null);
            } catch (TreeForm.UnknownBlock newer) {
                continue; // a species this server does not have (poplar before 26.3)
            } catch (TreeForm.FormException broken) {
                problems.add(FILE + ": " + broken.getMessage() + "; species " + key + " uses its built-in forms.");
                if (fallback != null && fallback.species.containsKey(sp)) out.put(sp, fallback.species.get(sp));
                continue;
            }
            ConfigurationSection variants = s.getConfigurationSection("variants");
            List<TreeForm> list = new ArrayList<>();
            if (variants != null) for (String id : variants.getKeys(false)) {
                ConfigurationSection v = variants.getConfigurationSection(id);
                try {
                    if (v == null) throw new TreeForm.FormException("species." + key + ".variants." + id, "must be a section");
                    list.add(TreeForm.parse(sp, id, v, palette));
                } catch (TreeForm.UnknownBlock newer) {
                    // left out on this server
                } catch (TreeForm.FormException broken) {
                    TreeForm known = fallback == null ? null : fallback.variant(sp, id);
                    problems.add(FILE + ": " + broken.getMessage() + (known != null ? "; the built-in " + id + " is used." : "; the variant is left out."));
                    if (known != null) list.add(known);
                }
            }
            if (!list.isEmpty()) out.put(sp, List.copyOf(list));
        }
        return new TreeForms(Collections.unmodifiableMap(out), List.copyOf(problems));
    }

    List<String> problems() { return problems; }

    boolean has(String name) { return species.containsKey(key(name)); }

    List<TreeForm> variants(String name) { return name == null ? List.of() : species.getOrDefault(key(name), List.of()); }

    TreeForm variant(String species, String id) {
        for (TreeForm f : variants(species)) if (f.id().equals(id)) return f;
        return null;
    }

    Map<String, List<TreeForm>> all() { return species; }

    int count() {
        int n = 0;
        for (List<TreeForm> l : species.values()) n += l.size();
        return n;
    }

    /** A variant of the species by weight (biome weights replace the weight in their biome); null when none fits. */
    TreeForm pick(String species, String biome, Random random) {
        List<TreeForm> list = variants(species);
        double total = 0;
        double[] weights = new double[list.size()];
        String b = biome == null ? "" : biome.replace("minecraft:", "");
        for (int i = 0; i < list.size(); i++) {
            TreeForm f = list.get(i);
            weights[i] = f.biomes().getOrDefault(b, f.weight());
            total += weights[i];
        }
        if (total <= 0) return null;
        double roll = random.nextDouble() * total;
        for (int i = 0; i < list.size(); i++) { roll -= weights[i]; if (roll < 0 && weights[i] > 0) return list.get(i); }
        for (int i = list.size() - 1; i >= 0; i--) if (weights[i] > 0) return list.get(i);
        return null;
    }

    static String key(String species) { return species.toLowerCase(Locale.ROOT); }
}
