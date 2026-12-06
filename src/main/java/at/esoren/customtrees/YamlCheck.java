package at.esoren.customtrees;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * A YAML file with a syntax error must never be saved over. Bukkit's {@code reloadConfig()} logs the error and leaves
 * an EMPTY config, so anything saved afterwards replaces the admin's file. This loads the file strictly first.
 */
final class YamlCheck {
    private static final Pattern MARK = Pattern.compile("line (\\d+), column (\\d+)");

    private YamlCheck() {}

    /** Null for a missing or valid file, else "line L, column C: problem" (SnakeYAML's last mark is the problem). */
    static String problem(File file) {
        if (file == null || Files.notExists(file.toPath())) return null;
        if (!file.isFile()) return "not a readable regular file";
        try {
            new YamlConfiguration().load(file);
            return null;
        } catch (InvalidConfigurationException invalid) {
            return describe(invalid);
        } catch (IOException | RuntimeException unreadable) {
            return String.valueOf(unreadable.getMessage());
        }
    }

    static String describe(Throwable failure) {
        String message = String.valueOf(failure.getMessage());
        String[] lines = message.split("\\R");
        String at = null, problem = null, previous = null;
        for (String line : lines) {
            Matcher mark = MARK.matcher(line);
            if (mark.find()) { at = "line " + mark.group(1) + ", column " + mark.group(2); problem = previous; continue; }
            String text = line.strip();
            if (!text.isEmpty() && !text.equals("^") && !line.startsWith("    ")) previous = text.replaceFirst("^[\\w.$]+(Exception|Error):\\s*", "");
        }
        if (at == null) return message.strip().replaceFirst("^[\\w.$]+(Exception|Error):\\s*", "");
        return problem == null || problem.isBlank() ? at : at + ": " + problem;
    }

    /**
     * The first step of start AND reload: reads {@code config.yml} unless it has a YAML error. A broken file is left
     * untouched and reported (SEVERE, once per call); on a reload nothing is read, so the last good settings stay
     * active; at startup world-changing features wait for recovery. Returns the problem, or null when the file was read.
     */
    static String readConfig(JavaPlugin plugin, boolean reload) {
        File file = new File(plugin.getDataFolder(), "config.yml");
        String problem = problem(file);
        if (problem == null) {
            plugin.reloadConfig();
            return null;
        }
        plugin.getLogger().severe("config.yml has a YAML error at " + problem + ". The file was not changed; "
                + (reload ? "the last good settings stay active." : "world changes are paused until the corrected file is loaded.")
                + " Fix the file and reload.");
        return problem;
    }

    /**
     * Loads a data file the plugin writes again later. A file with a YAML error is first copied aside
     * ({@link #backup}), so the next save cannot lose it, and null tells the store to suspend writes until recovery.
     */
    static YamlConfiguration loadData(Path file, Logger log) {
        YamlConfiguration yaml = new YamlConfiguration();
        if (file == null || Files.notExists(file)) return yaml;
        try { yaml.load(file.toFile()); }
        catch (IOException | InvalidConfigurationException | RuntimeException unreadable) {
            if (Files.isRegularFile(file)) backup(file, log);
            log.severe(file.getFileName() + " could not be read. Restore the file and restart to resume writes.");
            return null;
        }
        return yaml;
    }

    /**
     * Before a data file that failed to parse is written again: copies it to {@code <name>.broken-<yyyyMMdd-HHmmss>}
     * and logs that. Returns the copy, or null when the file is missing or valid.
     */
    static Path backup(Path file, Logger log) {
        String problem = problem(file.toFile());
        if (problem == null) return null;
        Path copy = file.resolveSibling(file.getFileName() + ".broken-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + "-" + java.util.UUID.randomUUID());
        try {
            Files.copy(file, copy, StandardCopyOption.COPY_ATTRIBUTES);
            log.severe(file.getFileName() + " has a YAML error at " + problem + "; it was copied to " + copy.getFileName() + " before it is written again.");
            return copy;
        } catch (IOException failure) {
            log.severe(file.getFileName() + " has a YAML error at " + problem + " and could not be copied (" + failure.getMessage() + ").");
            return null;
        }
    }
}
